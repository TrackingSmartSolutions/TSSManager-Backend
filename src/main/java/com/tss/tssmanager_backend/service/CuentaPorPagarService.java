package com.tss.tssmanager_backend.service;

import com.tss.tssmanager_backend.entity.CuentaPorPagar;
import com.tss.tssmanager_backend.entity.Plataforma;
import com.tss.tssmanager_backend.entity.Sim;
import com.tss.tssmanager_backend.entity.Transaccion;
import com.tss.tssmanager_backend.enums.ConceptoCreditoEnum;
import com.tss.tssmanager_backend.repository.CuentaPorPagarRepository;
import com.tss.tssmanager_backend.repository.SimRepository;
import com.tss.tssmanager_backend.repository.TransaccionRepository;
import org.hibernate.validator.internal.util.stereotypes.Lazy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class CuentaPorPagarService {

    @Autowired
    private CuentaPorPagarRepository cuentasPorPagarRepository;

    @Autowired
    private CreditoPlataformaService creditoPlataformaService;

    @Autowired
    private TransaccionRepository transaccionRepository;

    @Autowired
    private TransaccionService transaccionService;

    @Autowired
    private SimRepository simRepository;

    @Autowired
    private PlataformaService plataformaService;

    @Autowired
    @Lazy
    private ComisionService comisionService;

    @Autowired
    @org.springframework.context.annotation.Lazy
    private SimService simService;

    private static final Logger logger = LoggerFactory.getLogger(CuentaPorPagarService.class);

    /** Forma de pago por defecto para cuentas regeneradas de SIMs: 28 = Tarjeta de débito. */
    private static final String FORMA_PAGO_DEFAULT_SIM = "28";

    private static final ZoneId ZONA_MX = ZoneId.of("America/Mexico_City");

    public List<CuentaPorPagar> obtenerTodas(String estatus) {
        String filtro = ("Todas".equals(estatus) || estatus == null) ? null : estatus;
        List<CuentaPorPagar> cuentas = cuentasPorPagarRepository.findAllWithRelationsFiltered(filtro);

        Set<Integer> conComprobante = new HashSet<>(transaccionRepository.findCuentaPorPagarIdsConComprobante());
        for (CuentaPorPagar cuenta : cuentas) {
            cuenta.setTieneComprobante(conComprobante.contains(cuenta.getId()));
        }
        return cuentas;
    }

    /** URL del comprobante del último pago de la CxP que lo tenga, o null. */
    public String obtenerUrlUltimoComprobante(Integer cuentaPorPagarId) {
        return transaccionRepository
                .findFirstByCuentaPorPagarIdAndComprobantePagoUrlStartingWithOrderByFechaCreacionDescIdDesc(
                        cuentaPorPagarId, "http")
                .map(Transaccion::getComprobantePagoUrl)
                .orElse(null);
    }

    @Transactional
    public void marcarComoPagada(Integer id, LocalDate fechaPago, BigDecimal montoPago, String formaPago, Integer usuarioId, boolean regenerarAutomaticamente, Integer cantidadCreditos) {
        marcarComoPagada(id, fechaPago, montoPago, formaPago, usuarioId, regenerarAutomaticamente, cantidadCreditos, null);
    }

    /** @param fechaTransaccion fecha de la transacción de pago; si es null se usa la de la CxP. */
    @Transactional
    public void marcarComoPagada(Integer id, LocalDate fechaPago, BigDecimal montoPago, String formaPago, Integer usuarioId, boolean regenerarAutomaticamente, Integer cantidadCreditos, LocalDate fechaTransaccion) {
        marcarComoPagada(id, fechaPago, montoPago, formaPago, usuarioId, regenerarAutomaticamente, cantidadCreditos, fechaTransaccion, null);
    }

    /** @param comprobanteUrl URL ya subida del comprobante de este pago; null si no se adjuntó. */
    @Transactional
    public void marcarComoPagada(Integer id, LocalDate fechaPago, BigDecimal montoPago, String formaPago, Integer usuarioId, boolean regenerarAutomaticamente, Integer cantidadCreditos, LocalDate fechaTransaccion, String comprobanteUrl) {
        CuentaPorPagar cuenta = cuentasPorPagarRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new IllegalArgumentException("Cuenta por pagar no encontrada con ID: " + id));

        if ("Pagado".equals(cuenta.getEstatus())) {
            logger.warn("Intento de pago sobre cuenta ya pagada. ID: {}", id);
            throw new IllegalArgumentException("La cuenta por pagar " + id + " ya está pagada.");
        }

        Transaccion transaccionOriginal = transaccionRepository.findById(cuenta.getTransaccion().getId())
                .orElseThrow(() -> new IllegalArgumentException("Transacción no encontrada"));

        // Validar que el monto de pago sea válido
        BigDecimal saldoActual = cuenta.getSaldoPendiente() != null ? cuenta.getSaldoPendiente() : cuenta.getMonto();
        if (montoPago.compareTo(BigDecimal.ZERO) <= 0 || montoPago.compareTo(saldoActual) > 0) {
            throw new IllegalArgumentException("El monto de pago debe ser mayor a 0 y menor o igual al saldo pendiente");
        }

        // Actualizar montos
        BigDecimal montoAcumulado = cuenta.getMontoPagado().add(montoPago);
        BigDecimal nuevoSaldo = cuenta.getMonto().subtract(montoAcumulado);

        cuenta.setMontoPagado(montoAcumulado);
        cuenta.setSaldoPendiente(nuevoSaldo);

        // Determinar estatus basado en el saldo
        boolean cuentaCompletamentePagada = nuevoSaldo.compareTo(BigDecimal.ZERO) == 0;

        if (cuentaCompletamentePagada) {
            cuenta.setEstatus("Pagado");
            actualizarVigenciaSim(cuenta, cuenta.getFechaPago());
        } else {
            cuenta.setEstatus("En proceso");
        }

        cuenta.setFormaPago(formaPago);

        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        ZonedDateTime fechaLocal = ZonedDateTime.now(ZoneId.of("America/Mexico_City"));
        String fechaFormateada = fechaLocal.format(formatter);
        String nota = String.format("Pago de $%s el %s", montoPago, fechaFormateada);
        cuenta.setNota(cuenta.getNota() != null ? cuenta.getNota() + " - " + nota : nota);

        cuentasPorPagarRepository.save(cuenta);

        LocalDate fechaRegistroPago = fechaTransaccion != null ? fechaTransaccion : cuenta.getFechaPago();

        Transaccion transaccionPago = new Transaccion();
        transaccionPago.setFecha(fechaRegistroPago);
        transaccionPago.setTipo(com.tss.tssmanager_backend.enums.TipoTransaccionEnum.GASTO);
        transaccionPago.setCategoria(transaccionOriginal.getCategoria());
        transaccionPago.setCuenta(cuenta.getCuenta());
        transaccionPago.setMonto(montoPago);
        transaccionPago.setEsquema(com.tss.tssmanager_backend.enums.EsquemaTransaccionEnum.UNICA);
        transaccionPago.setFechaPago(fechaRegistroPago);
        transaccionPago.setFormaPago(formaPago);
        transaccionPago.setNotas("Transacción generada desde Cuentas por Pagar - " + (transaccionOriginal.getNotas() != null ? transaccionOriginal.getNotas() : ""));
        transaccionPago.setFechaCreacion(LocalDateTime.now());
        transaccionPago.setFechaModificacion(LocalDateTime.now());
        transaccionPago.setCuentaPorPagarId(cuenta.getId());
        transaccionPago.setComprobantePagoUrl(comprobanteUrl);

        transaccionRepository.save(transaccionPago);

        if (transaccionOriginal.getCategoria() != null &&
                transaccionOriginal.getCategoria().getId() == 17) {
            try {
                comisionService.aplicarPagoComisiones(cuenta.getCuenta().getId(), montoPago);
            } catch (Exception e) {
                logger.error("Error al aplicar pago de comisiones de la CxP {}", cuenta.getId(), e);
            }
        }

        registrarAbonoCreditos(transaccionOriginal, montoPago, cuenta, cantidadCreditos);

        if (cuentaCompletamentePagada) {
            verificarYRegenerarSiEsNecesario(cuenta, transaccionOriginal, regenerarAutomaticamente, cuenta.getFechaPago(), formaPago);
        }
    }

    private void registrarAbonoCreditos(Transaccion transaccion, BigDecimal monto, CuentaPorPagar cuenta, Integer cantidadCreditos) {
        if (transaccion.getCategoria() != null &&
                (transaccion.getCategoria().getDescripcion().toLowerCase().contains("créditos plataforma") ||
                        transaccion.getCategoria().getDescripcion().toLowerCase().contains("licencias"))) {

            Plataforma plataforma = determinarPlataformaPorCuenta(transaccion.getCuenta());

            if (plataforma != null && cantidadCreditos != null && cantidadCreditos > 0) {
                LocalDateTime fechaPagoDateTime = cuenta.getFechaPago().atStartOfDay();

                // Diferenciar entre licencias (Fulltrack/F/Basic) y créditos (Track Solid/WhatsGPS)
                if (plataforma.getId().equals(5) || plataforma.getId().equals(6)) {
                    // Es una plataforma de LICENCIAS
                    String nota = String.format("Compra de %d licencias para %s",
                            cantidadCreditos, plataforma.getNombrePlataforma());

                    creditoPlataformaService.registrarCompraLicencias(
                            plataforma,
                            cantidadCreditos,
                            nota,
                            transaccion.getId(),
                            cuenta.getId(),
                            fechaPagoDateTime
                    );
                } else {
                    // Es una plataforma de CRÉDITOS
                    String subtipo = determinarSubtipoPorCuenta(transaccion.getCuenta());
                    ConceptoCreditoEnum concepto = ConceptoCreditoEnum.COMPRA;
                    String nota = String.format("Compra de %d créditos", cantidadCreditos);

                    creditoPlataformaService.registrarAbonoConSubtipo(
                            plataforma,
                            concepto,
                            new BigDecimal(cantidadCreditos),
                            nota,
                            transaccion.getId(),
                            cuenta.getId(),
                            subtipo,
                            fechaPagoDateTime
                    );
                }
            }
        }
    }


    private String determinarSubtipoPorCuenta(com.tss.tssmanager_backend.entity.CuentasTransacciones cuenta) {
        if (cuenta == null || cuenta.getNombre() == null) return null;

        String nombreCuenta = cuenta.getNombre().toLowerCase();

        if (nombreCuenta.contains("whatsgps anual")) {
            return "ANUAL";
        } else if (nombreCuenta.contains("whatsgps vitalicia")) {
            return "VITALICIA";
        }

        return null;
    }

    private Plataforma determinarPlataformaPorCuenta(com.tss.tssmanager_backend.entity.CuentasTransacciones cuenta) {
        if (cuenta == null || cuenta.getNombre() == null) return null;

        String nombreCuenta = cuenta.getNombre().toLowerCase();

        if (nombreCuenta.contains("whatsgps")) {
            return plataformaService.obtenerTodasLasPlataformas().stream()
                    .filter(p -> "WhatsGPS".equals(p.getNombrePlataforma()))
                    .findFirst()
                    .orElse(null);
        } else if (nombreCuenta.contains("tracksolid") || nombreCuenta.contains("track solid")) {
            return plataformaService.obtenerTodasLasPlataformas().stream()
                    .filter(p -> "Track Solid".equals(p.getNombrePlataforma()))
                    .findFirst()
                    .orElse(null);
        } else if (nombreCuenta.contains("fulltrack")) {
            return plataformaService.obtenerTodasLasPlataformas().stream()
                    .filter(p -> "Fulltrack".equals(p.getNombrePlataforma()))
                    .findFirst()
                    .orElse(null);
        } else if (nombreCuenta.contains("f/basic") || nombreCuenta.contains("fbasic")) {
            return plataformaService.obtenerTodasLasPlataformas().stream()
                    .filter(p -> "F/Basic".equals(p.getNombrePlataforma()))
                    .findFirst()
                    .orElse(null);
        }

        return null;
    }

    @Transactional
    public void marcarComoPagada(Integer id, BigDecimal monto, String formaPago, Integer usuarioId) {
        marcarComoPagada(id, LocalDate.now(), monto, formaPago, usuarioId, false, null);
    }

    @Transactional
    public CuentaPorPagar actualizarCuentaPorPagar(Integer id, LocalDate fechaPago, BigDecimal monto, String formaPago, String nota) {
        CuentaPorPagar cuenta = cuentasPorPagarRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Cuenta por pagar no encontrada con ID: " + id));

        if ("Pagado".equals(cuenta.getEstatus())) {
            throw new IllegalStateException("No se puede editar una cuenta que ya está pagada");
        }

        if (fechaPago != null) {
            cuenta.setFechaPago(fechaPago);
        }

        if (formaPago != null && !formaPago.isEmpty()) {
            cuenta.setFormaPago(formaPago);
        }

        if (nota != null) {
            cuenta.setNota(nota);
        }

        if (monto != null) {
            cuenta.setMonto(monto);
            BigDecimal montoPagado = cuenta.getMontoPagado() != null ? cuenta.getMontoPagado() : BigDecimal.ZERO;
            BigDecimal nuevoSaldo = monto.subtract(montoPagado);
            cuenta.setSaldoPendiente(nuevoSaldo);
        }

        BigDecimal montoPagadoActual = cuenta.getMontoPagado() != null ? cuenta.getMontoPagado() : BigDecimal.ZERO;
        BigDecimal saldoActual = cuenta.getSaldoPendiente() != null ? cuenta.getSaldoPendiente() : cuenta.getMonto();
        LocalDate hoy = LocalDate.now(ZONA_MX);

        boolean quedoPagada = false;
        if (saldoActual.compareTo(BigDecimal.ZERO) <= 0) {
            cuenta.setEstatus("Pagado");
            quedoPagada = true;

        } else if (montoPagadoActual.compareTo(BigDecimal.ZERO) > 0) {
            cuenta.setEstatus("En proceso");

        } else {
            if (cuenta.getFechaPago().isBefore(hoy)) {
                cuenta.setEstatus("Vencida");
            } else {
                cuenta.setEstatus("Pendiente");
            }
        }

        CuentaPorPagar guardada = cuentasPorPagarRepository.save(cuenta);
        if (quedoPagada) {
            completarCuentaPagadaSinPago(guardada);
        }
        return guardada;
    }

    /**
     * Fija el monto y recalcula saldo y estatus con la misma regla del trigger de BD.
     * Devuelve true solo si la cuenta pasó a "Pagado" desde otro estatus.
     */
    static boolean aplicarNuevoMonto(CuentaPorPagar cuenta, BigDecimal nuevoMonto) {
        boolean yaPagada = "Pagado".equals(cuenta.getEstatus());
        BigDecimal montoPagado = cuenta.getMontoPagado() != null ? cuenta.getMontoPagado() : BigDecimal.ZERO;
        BigDecimal nuevoSaldo = nuevoMonto.subtract(montoPagado);

        cuenta.setMonto(nuevoMonto);
        cuenta.setSaldoPendiente(nuevoSaldo);

        if (nuevoSaldo.compareTo(BigDecimal.ZERO) <= 0) {
            cuenta.setEstatus("Pagado");
            return !yaPagada;
        }
        if (montoPagado.compareTo(BigDecimal.ZERO) > 0) {
            cuenta.setEstatus("En proceso");
        }
        return false;
    }

    /**
     * Para una CxP de SIM que quedó pagada por un ajuste de monto (sin pago): renueva la vigencia y genera
     * la siguiente CxP igual que un pago normal, pero sin registrar transacción de pago.
     * Corre en la transacción de quien la llama; si la regeneración falla, lanza la excepción.
     */
    public void completarCuentaPagadaSinPago(CuentaPorPagar cuenta) {
        if (cuenta.getSim() == null || !"Pagado".equals(cuenta.getEstatus())) {
            return;
        }
        actualizarVigenciaSim(cuenta, cuenta.getFechaPago());
        verificarYRegenerarSiEsNecesario(cuenta, cuenta.getTransaccion(), false, cuenta.getFechaPago(),
                cuenta.getFormaPago());
        logger.info("CxP {} de la SIM {} quedó pagada por ajuste de monto: vigencia renovada y regeneración evaluada",
                cuenta.getId(), cuenta.getSim().getNumero());
    }

    @Transactional
    public void eliminarCuentaPorPagar(Integer id, Integer usuarioId) {
        CuentaPorPagar cuenta = cuentasPorPagarRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("La cuenta por pagar con ID " + id + " no existe."));

        if (cuenta.getSim() != null) {
            throw new IllegalStateException("No es posible eliminar esta cuenta porque está vinculada a la SIM número: " + cuenta.getSim().getNumero());
        }
        cuentasPorPagarRepository.delete(cuenta);
    }

    /** Con día de corte, el del mes siguiente a la CxP sin retroceder; sin corte, +30 días. Propaga errores. */
    private void actualizarVigenciaSim(CuentaPorPagar cuenta, LocalDate fechaReferencia) {
        Sim sim = cuenta.getSim();
        if (sim == null) {
            return;
        }
        LocalDate vigenciaActual = sim.getVigencia() != null ? sim.getVigencia().toLocalDate() : null;
        LocalDate nuevaVigencia;
        if (sim.getTarifa() != null && sim.getTarifa().tieneDiaCorte()) {
            nuevaVigencia = sim.getTarifa().vigenciaRenovada(vigenciaActual, cuenta.getFechaPago());
        } else {
            nuevaVigencia = fechaReferencia.plusDays(30);
        }

        sim.setVigencia(Date.valueOf(nuevaVigencia));
        simRepository.save(sim);

        logger.info("Vigencia de SIM {} actualizada de {} a {} (CxP {} con fecha {})",
                sim.getNumero(), vigenciaActual, nuevaVigencia, cuenta.getId(), cuenta.getFechaPago());
    }

    private void verificarYRegenerarSiEsNecesario(CuentaPorPagar cuentaPagada, Transaccion transaccionOriginal, boolean regenerarAutomaticamente, LocalDate fechaPagoReal, String formaPago) {
        if (!"Pagado".equals(cuentaPagada.getEstatus())) {
            return;
        }

        boolean esUltimaCuentaDeLaSerie = cuentaPagada.getNumeroPago().equals(cuentaPagada.getTotalPagos());
        boolean noEsUnica = !transaccionOriginal.getEsquema().name().equals("UNICA");
        boolean estaLigadaASim = cuentaPagada.getSim() != null;

        if (esUltimaCuentaDeLaSerie && noEsUnica) {
            if (regenerarAutomaticamente || estaLigadaASim) {
                regenerarCuentasPorPagar(transaccionOriginal, fechaPagoReal, null, formaPago);
            }
        }
    }

    @Transactional
    public void regenerarCuentasPorPagarManual(Integer transaccionId, LocalDate fechaUltimoPago, BigDecimal nuevoMonto, String ultimaFormaPago) {
        Transaccion transaccionOriginal = transaccionRepository.findById(transaccionId)
                .orElseThrow(() -> new IllegalArgumentException("Transacción no encontrada"));

        regenerarCuentasPorPagar(transaccionOriginal, fechaUltimoPago, nuevoMonto, ultimaFormaPago);
    }

    @Transactional
    public void regenerarCuentasPorPagarManual(Integer transaccionId, LocalDate fechaUltimoPago, String ultimaFormaPago) {
        regenerarCuentasPorPagarManual(transaccionId, fechaUltimoPago, null, ultimaFormaPago);
    }

    @Transactional
    public void regenerarCuentasPorPagarManual(Integer transaccionId, LocalDate fechaUltimoPago) {
        regenerarCuentasPorPagarManual(transaccionId, fechaUltimoPago, null, null);
    }

    private void regenerarCuentasPorPagar(Transaccion transaccionOriginal, LocalDate fechaUltimoPago) {
        regenerarCuentasPorPagar(transaccionOriginal, fechaUltimoPago, null, null);
    }

    private void regenerarCuentasPorPagar(Transaccion transaccionOriginal, LocalDate fechaUltimoPago, BigDecimal nuevoMonto, String nuevaFormaPago) {
        try {
            Sim simAsociada = null;
            List<CuentaPorPagar> cuentasOriginales = cuentasPorPagarRepository.findByTransaccionId(transaccionOriginal.getId());
            if (!cuentasOriginales.isEmpty() && cuentasOriginales.get(0).getSim() != null) {
                simAsociada = cuentasOriginales.get(0).getSim();
            }

            if (simAsociada != null) {
                long abiertas = cuentasPorPagarRepository.countCuentasAbiertasPorSim(simAsociada.getId());
                if (abiertas > 0) {
                    logger.warn("REGENERACION OMITIDA - SIM {} (id {}) ya tiene {} cuenta(s) abierta(s). " +
                                    "Transaccion origen: {}",
                            simAsociada.getNumero(), simAsociada.getId(), abiertas, transaccionOriginal.getId());
                    return;
                }
            }

            if (simAsociada != null && nuevoMonto == null) {
                nuevoMonto = simAsociada.getRecarga();
            }

            Transaccion nuevaTransaccion = new Transaccion();
            nuevaTransaccion.setFecha(fechaUltimoPago);
            nuevaTransaccion.setTipo(transaccionOriginal.getTipo());
            nuevaTransaccion.setCategoria(transaccionOriginal.getCategoria());

            if (simAsociada != null) {
                com.tss.tssmanager_backend.entity.CuentasTransacciones cuentaCorrecta =
                        simService.resolverCuentaParaSim(simAsociada, transaccionOriginal.getCategoria());
                nuevaTransaccion.setCuenta(cuentaCorrecta);
            } else {
                nuevaTransaccion.setCuenta(transaccionOriginal.getCuenta());
            }

            nuevaTransaccion.setMonto(nuevoMonto != null ? nuevoMonto : transaccionOriginal.getMonto());
            nuevaTransaccion.setEsquema(transaccionOriginal.getEsquema());

            LocalDate proximaFechaPago;
            if (simAsociada != null && simAsociada.getTarifa() != null && simAsociada.getTarifa().tieneDiaCorte()) {
                proximaFechaPago = simAsociada.getTarifa().corteMesSiguiente(fechaUltimoPago);
            } else {
                proximaFechaPago = calcularProximaFechaPago(fechaUltimoPago, transaccionOriginal.getEsquema());
            }
            nuevaTransaccion.setFechaPago(proximaFechaPago);

            String formaPagoFinal;
            if (simAsociada != null) {
                formaPagoFinal = FORMA_PAGO_DEFAULT_SIM;
            } else if (nuevaFormaPago != null && !nuevaFormaPago.isEmpty()) {
                formaPagoFinal = nuevaFormaPago;
            } else {
                formaPagoFinal = transaccionOriginal.getFormaPago();
            }
            nuevaTransaccion.setFormaPago(formaPagoFinal);

            String notaOriginal = transaccionOriginal.getNotas() != null ? transaccionOriginal.getNotas() : "";
            String notaLimpia = limpiarNotaRegenerada(notaOriginal);

            nuevaTransaccion.setNotas("Serie regenerada - " + notaLimpia);
            nuevaTransaccion.setNumeroPagos(transaccionOriginal.getNumeroPagos());
            nuevaTransaccion.setFechaCreacion(LocalDateTime.now());
            nuevaTransaccion.setFechaModificacion(LocalDateTime.now());

            transaccionService.agregarTransaccion(nuevaTransaccion);

            LocalDate hoy = LocalDate.now(ZoneId.of("America/Mexico_City"));
            List<CuentaPorPagar> nuevasCuentas = cuentasPorPagarRepository.findByTransaccionId(nuevaTransaccion.getId());

            for (CuentaPorPagar nuevaCuenta : nuevasCuentas) {
                if (simAsociada != null) {
                    nuevaCuenta.setSim(simAsociada);
                    nuevaCuenta.setFormaPago(FORMA_PAGO_DEFAULT_SIM);
                }
                if ("Pendiente".equals(nuevaCuenta.getEstatus())
                        && nuevaCuenta.getFechaPago() != null
                        && nuevaCuenta.getFechaPago().isBefore(hoy)) {
                    nuevaCuenta.setEstatus("Vencida");
                }
                cuentasPorPagarRepository.save(nuevaCuenta);
            }

            if (simAsociada != null) {
                logger.info("SIM {} asociada a {} nueva(s) cuenta(s) por pagar con fecha {}",
                        simAsociada.getNumero(), nuevasCuentas.size(), proximaFechaPago);
            }

        } catch (Exception e) {
            logger.error("Error al regenerar cuentas por pagar de la transacción {}", transaccionOriginal.getId(), e);
            throw new RuntimeException("Error crítico al regenerar cuentas por pagar: " + e.getMessage(), e);
        }
    }

    private String limpiarNotaRegenerada(String nota) {
        if (nota == null || nota.isEmpty()) {
            return "";
        }
        return nota.replaceAll("(?i)serie regenerada\\s*-\\s*", "").trim();
    }

    private LocalDate calcularProximaFechaPago(LocalDate fechaUltimoPago, com.tss.tssmanager_backend.enums.EsquemaTransaccionEnum esquema) {
        switch (esquema) {
            case SEMANAL:
                return fechaUltimoPago.plusWeeks(1);
            case QUINCENAL:
                return fechaUltimoPago.plusDays(15);
            case MENSUAL:
                return fechaUltimoPago.plusDays(30);
            case BIMESTRAL:
                return fechaUltimoPago.plusDays(60);
            case TRIMESTRAL:
                return fechaUltimoPago.plusDays(90);
            case SEMESTRAL:
                return fechaUltimoPago.plusDays(180);
            case ANUAL:
                return fechaUltimoPago.plusDays(365);
            default:
                return fechaUltimoPago.plusDays(30);
        }
    }

    public CuentaPorPagar obtenerPorId(Integer id) {
        return cuentasPorPagarRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Cuenta por pagar no encontrada con ID: " + id));
    }

    @Transactional
    public void revertirPagoDesdeTransaccion(Transaccion transaccion) {
        if (transaccion.getCuentaPorPagarId() == null) return;

        CuentaPorPagar cuenta = cuentasPorPagarRepository.findById(transaccion.getCuentaPorPagarId())
                .orElse(null);

        if (cuenta == null) return;
        Integer cuentaTxId  = transaccion.getCuenta() != null ? transaccion.getCuenta().getId() : null;
        Integer cuentaCppId = cuenta.getCuenta() != null ? cuenta.getCuenta().getId() : null;
        if (cuentaTxId != null && cuentaCppId != null && !cuentaTxId.equals(cuentaCppId)) {
            logger.warn("REVERSION OMITIDA - La transaccion {} apunta a la cuenta por pagar {} " +
                            "pero pertenece a otra cuenta contable (tx: {}, cpp: {}). Revisar manualmente.",
                    transaccion.getId(), cuenta.getId(), cuentaTxId, cuentaCppId);
            return;
        }

        BigDecimal montoEliminado = transaccion.getMonto();
        BigDecimal pagadoActual = cuenta.getMontoPagado() != null ? cuenta.getMontoPagado() : BigDecimal.ZERO;
        BigDecimal nuevoPagado = pagadoActual.subtract(montoEliminado);

        if (nuevoPagado.compareTo(BigDecimal.ZERO) < 0) {
            nuevoPagado = BigDecimal.ZERO;
        }

        cuenta.setMontoPagado(nuevoPagado);
        BigDecimal nuevoSaldo = cuenta.getMonto().subtract(nuevoPagado);
        cuenta.setSaldoPendiente(nuevoSaldo);

        LocalDate hoy = LocalDate.now(ZoneId.of("America/Mexico_City"));

        if (nuevoSaldo.compareTo(BigDecimal.ZERO) <= 0) {
            cuenta.setEstatus("Pagado");
        } else if (nuevoPagado.compareTo(BigDecimal.ZERO) > 0) {
            cuenta.setEstatus("En proceso");
        } else {
            cuenta.setEstatus(cuenta.getFechaPago().isBefore(hoy) ? "Vencida" : "Pendiente");
        }

        cuentasPorPagarRepository.save(cuenta);

        if (transaccion.getCategoria() != null
                && transaccion.getCategoria().getId() != null
                && transaccion.getCategoria().getId() == 17
                && cuenta.getCuenta() != null) {
            try {
                comisionService.revertirPagoComisiones(cuenta.getCuenta().getId(), montoEliminado);
                logger.info("Comisiones revertidas para cuenta ID {} por monto {}",
                        cuenta.getCuenta().getId(), montoEliminado);
            } catch (Exception e) {
                logger.error("Error al revertir comisiones para cuenta por pagar ID {}: {}",
                        cuenta.getId(), e.getMessage());
            }
        }
    }

    @Transactional
    public void eliminarCuentasPendientesPorSim(Integer simId) {
        try {
            int eliminadas = cuentasPorPagarRepository.deleteBySimIdSinPagos(simId);
            System.out.println(eliminadas + " cuentas por pagar (Pendiente/Vencida sin pagos) eliminadas para SIM ID: " + simId);
        } catch (Exception e) {
            System.err.println("Error al eliminar cuentas por pagar pendientes: " + e.getMessage());
            throw new RuntimeException("Error al eliminar cuentas por pagar asociadas a la SIM", e);
        }
    }
}