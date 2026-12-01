package com.tss.tssmanager_backend.service;

import com.tss.tssmanager_backend.entity.Emisor;
import com.tss.tssmanager_backend.entity.Empresa;
import com.tss.tssmanager_backend.entity.SolicitudFacturaNota;
import com.tss.tssmanager_backend.enums.TipoDocumentoSolicitudEnum;
import com.tss.tssmanager_backend.repository.FacturaRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Cálculo único de impuestos de solicitudes de factura y notas; las cotizaciones no lo usan. */
@Service
public class CalculadoraImpuestosService {

    public enum TipoPersona { FISICA, MORAL }

    public static final BigDecimal TASA_IVA = new BigDecimal("0.16");
    public static final BigDecimal TASA_ISR_RETENIDO = new BigDecimal("0.0125");
    public static final BigDecimal TASA_ESTATAL = new BigDecimal("0.02");

    /** Receptores a los que un emisor persona física les retiene ISR. */
    public static final Set<String> REGIMENES_RECEPTOR_CON_RETENCION = Set.of("601", "627");

    /** Regímenes de persona moral; el resto se trata como persona física. */
    public static final Set<String> REGIMENES_PERSONA_MORAL =
            Set.of("601", "603", "609", "620", "622", "623", "624", "627", "628");

    /** RFC genéricos del SAT (público en general y extranjeros). */
    public static final Set<String> RFC_GENERICOS = Set.of("XAXX010101000", "XEXX010101000");

    /** CP de Guanajuato: 36000 a 38999 (5 dígitos). */
    private static final Pattern CP_GUANAJUATO = Pattern.compile("\\b3[678]\\d{3}\\b");

    private static final int ESCALA = 2;

    public record Desglose(BigDecimal subtotal, BigDecimal iva, BigDecimal isrRetenido,
                           BigDecimal impuestoEstatal, BigDecimal total,
                           TipoPersona tipoPersonaEmisor, boolean esGuanajuato) {
        public BigDecimal retenciones() {
            return isrRetenido.add(impuestoEstatal);
        }
    }

    @Autowired(required = false)
    private FacturaRepository facturaRepository;

    public Desglose calcular(BigDecimal subtotal, TipoDocumentoSolicitudEnum tipo, Emisor emisor, Empresa receptor) {
        if (emisor == null) {
            throw new IllegalStateException("La solicitud no tiene emisor");
        }
        return calcular(subtotal, tipo, emisor.getRegimenFiscal(), emisor.getNombre(),
                receptor != null ? receptor.getRegimenFiscal() : null,
                receptor != null ? receptor.getDomicilioFiscal() : null);
    }

    /** Variante sin entidades (usada por los tests). */
    public Desglose calcular(BigDecimal subtotal, TipoDocumentoSolicitudEnum tipo, String regimenEmisor,
                             String nombreEmisor, String regimenReceptor, String domicilioReceptor) {
        BigDecimal base = escalar(subtotal != null ? subtotal : BigDecimal.ZERO);

        if (tipo != TipoDocumentoSolicitudEnum.SOLICITUD_DE_FACTURA) {
            return new Desglose(base, cero(), cero(), cero(), base, null, false);
        }

        TipoPersona tipoPersona = tipoPersonaDeRegimen(regimenEmisor, nombreEmisor);
        BigDecimal iva = escalar(base.multiply(TASA_IVA));
        BigDecimal isr = cero();
        BigDecimal estatal = cero();
        boolean guanajuato = false;

        if (tipoPersona == TipoPersona.FISICA
                && regimenReceptor != null
                && REGIMENES_RECEPTOR_CON_RETENCION.contains(regimenReceptor.trim())) {
            isr = escalar(base.multiply(TASA_ISR_RETENIDO));
            guanajuato = esGuanajuato(domicilioReceptor);
            if (guanajuato) {
                estatal = escalar(base.multiply(TASA_ESTATAL));
            }
        }

        BigDecimal total = base.add(iva).subtract(isr).subtract(estatal);
        return new Desglose(base, iva, isr, estatal, total, tipoPersona, guanajuato);
    }

    public static TipoPersona tipoPersonaDeRegimen(String regimen, String nombreEmisor) {
        if (regimen == null || regimen.isBlank()) {
            throw new IllegalStateException("El emisor " + (nombreEmisor != null ? nombreEmisor : "")
                    + " no tiene régimen fiscal. Captúrelo en el catálogo de emisores.");
        }
        return REGIMENES_PERSONA_MORAL.contains(regimen.trim()) ? TipoPersona.MORAL : TipoPersona.FISICA;
    }

    public static boolean esGuanajuato(String domicilio) {
        if (domicilio == null) {
            return false;
        }
        String d = domicilio.toLowerCase(Locale.ROOT);
        return d.contains("gto") || d.contains("guanajuato") || CP_GUANAJUATO.matcher(d).find();
    }

    /** RFC de 12 caracteres = persona moral, 13 = física; los RFC genéricos quedan exentos. */
    public static void validarRegimenEmisor(String regimen, String rfc) {
        if (regimen == null || regimen.isBlank()) {
            throw new IllegalArgumentException("El régimen fiscal del emisor es obligatorio.");
        }
        String rfcLimpio = rfc != null ? rfc.trim().toUpperCase(Locale.ROOT) : "";
        if (RFC_GENERICOS.contains(rfcLimpio)) {
            return;
        }
        TipoPersona tipo = REGIMENES_PERSONA_MORAL.contains(regimen.trim()) ? TipoPersona.MORAL : TipoPersona.FISICA;
        if (rfcLimpio.length() == 12 && tipo != TipoPersona.MORAL) {
            throw new IllegalArgumentException("El RFC " + rfcLimpio + " es de persona moral (12 caracteres), pero el régimen "
                    + regimen + " es de persona física. Verifique el régimen o el RFC.");
        }
        if (rfcLimpio.length() == 13 && tipo != TipoPersona.FISICA) {
            throw new IllegalArgumentException("El RFC " + rfcLimpio + " es de persona física (13 caracteres), pero el régimen "
                    + regimen + " es de persona moral. Verifique el régimen o el RFC.");
        }
    }

    public boolean estaTimbrada(SolicitudFacturaNota solicitud) {
        return facturaRepository != null
                && solicitud.getIdentificador() != null
                && facturaRepository.findByNoSolicitud(solicitud.getIdentificador()).isPresent();
    }

    private static BigDecimal escalar(BigDecimal valor) {
        return valor.setScale(ESCALA, RoundingMode.HALF_UP);
    }

    private static BigDecimal cero() {
        return BigDecimal.ZERO.setScale(ESCALA);
    }
}
