package com.tss.tssmanager_backend.service;

import com.tss.tssmanager_backend.dto.AjusteVigenciasReporteDTO;
import com.tss.tssmanager_backend.dto.AjusteVigenciasReporteDTO.Accion;
import com.tss.tssmanager_backend.entity.CuentaPorPagar;
import com.tss.tssmanager_backend.entity.Sim;
import com.tss.tssmanager_backend.enums.ResponsableSimEnum;
import com.tss.tssmanager_backend.enums.TarifaSimEnum;
import com.tss.tssmanager_backend.repository.CuentaPorPagarRepository;
import com.tss.tssmanager_backend.repository.SimRepository;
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
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * TSS-001: ajuste único, al publicar, de las vigencias de SIM M2M/Movistar y sus CxP Pendientes al
 * próximo día de corte. Las CxP Vencidas y En proceso conservan su fecha (y su SIM su vigencia).
 * Con {@code dryRun = true} solo informa; no escribe nada.
 */
@Service
public class AjusteVigenciasService {

    private static final Logger logger = LoggerFactory.getLogger(AjusteVigenciasService.class);
    private static final ZoneId ZONA_MX = ZoneId.of("America/Mexico_City");

    @Autowired
    private SimRepository simRepository;

    @Autowired
    private CuentaPorPagarRepository cuentaPorPagarRepository;

    @Transactional
    public AjusteVigenciasReporteDTO ajustar(boolean dryRun) {
        LocalDate hoy = LocalDate.now(ZONA_MX);
        AjusteVigenciasReporteDTO reporte = new AjusteVigenciasReporteDTO();
        reporte.setDryRun(dryRun);
        reporte.setFechaEjecucion(LocalDateTime.now(ZONA_MX));

        for (TarifaSimEnum tarifa : TarifaSimEnum.values()) {
            if (!tarifa.tieneDiaCorte()) {
                continue;
            }
            LocalDate fechaCorte = tarifa.proximoCorteDesde(hoy);
            AjusteVigenciasReporteDTO.ResumenTarifa resumen = new AjusteVigenciasReporteDTO.ResumenTarifa();
            resumen.setTarifa(tarifa.name());
            resumen.setFechaCorte(fechaCorte);

            List<Sim> sims = simRepository.findByTarifaAndResponsableOrderByNumeroAsc(tarifa, ResponsableSimEnum.TSS);
            Map<Integer, List<CuentaPorPagar>> abiertasPorSim = cuentaPorPagarRepository.findAbiertasPorTarifa(tarifa)
                    .stream()
                    .collect(Collectors.groupingBy(c -> c.getSim().getId()));
            resumen.setSims(sims.size());

            for (Sim sim : sims) {
                AjusteVigenciasReporteDTO.Fila fila = evaluar(sim, abiertasPorSim.getOrDefault(sim.getId(), List.of()),
                        tarifa, fechaCorte, dryRun);
                reporte.getFilas().add(fila);
                switch (fila.getAccion()) {
                    case MOVER -> resumen.setMover(resumen.getMover() + 1);
                    case SIN_CAMBIO -> resumen.setSinCambio(resumen.getSinCambio() + 1);
                    case CONSERVA -> resumen.setConserva(resumen.getConserva() + 1);
                    case REVISAR -> resumen.setRevisar(resumen.getRevisar() + 1);
                }
            }
            reporte.getResumen().add(resumen);
            logger.info("Ajuste de vigencias {} {} (corte {}): mover {}, sin cambio {}, conserva {}, revisar {}",
                    dryRun ? "[SIMULACIÓN]" : "[APLICADO]", tarifa, fechaCorte, resumen.getMover(),
                    resumen.getSinCambio(), resumen.getConserva(), resumen.getRevisar());
        }
        return reporte;
    }

    private AjusteVigenciasReporteDTO.Fila evaluar(Sim sim, List<CuentaPorPagar> abiertas, TarifaSimEnum tarifa,
                                                  LocalDate fechaCorte, boolean dryRun) {
        AjusteVigenciasReporteDTO.Fila fila = new AjusteVigenciasReporteDTO.Fila();
        fila.setNumeroSim(sim.getNumero());
        fila.setTarifa(tarifa.name());
        LocalDate vigencia = sim.getVigencia() != null ? sim.getVigencia().toLocalDate() : null;
        fila.setVigenciaActual(vigencia);
        fila.setVigenciaNueva(vigencia);

        if (abiertas.isEmpty()) {
            fila.setAccion(Accion.REVISAR);
            fila.setMotivo("La SIM no tiene CxP abierta");
            return fila;
        }

        CuentaPorPagar cuenta = abiertas.get(0);
        fila.setCuentaId(cuenta.getId());
        fila.setFolio(cuenta.getFolio());
        fila.setEstatus(cuenta.getEstatus());
        fila.setFechaActual(cuenta.getFechaPago());
        fila.setFechaNueva(cuenta.getFechaPago());

        if (abiertas.size() > 1) {
            fila.setAccion(Accion.REVISAR);
            fila.setMotivo("La SIM tiene " + abiertas.size() + " CxP abiertas (ids "
                    + abiertas.stream().map(c -> String.valueOf(c.getId())).collect(Collectors.joining(", ")) + ")");
            return fila;
        }

        boolean conAbono = cuenta.getMontoPagado() != null && cuenta.getMontoPagado().compareTo(BigDecimal.ZERO) > 0;
        if (!"Pendiente".equals(cuenta.getEstatus()) || conAbono) {
            fila.setAccion(Accion.CONSERVA);
            fila.setMotivo("CxP " + cuenta.getEstatus() + ": conserva su fecha");
            return fila;
        }

        fila.setVigenciaNueva(fechaCorte);
        fila.setFechaNueva(fechaCorte);
        if (fechaCorte.equals(vigencia) && fechaCorte.equals(cuenta.getFechaPago())) {
            fila.setAccion(Accion.SIN_CAMBIO);
            return fila;
        }

        fila.setAccion(Accion.MOVER);
        if (!dryRun) {
            cuenta.setFechaPago(fechaCorte);
            cuentaPorPagarRepository.save(cuenta);
            sim.setVigencia(Date.valueOf(fechaCorte));
            simRepository.save(sim);
            logger.info("Ajuste de vigencias: SIM {} vigencia {} → {}, CxP {} fecha {} → {}",
                    sim.getNumero(), vigencia, fechaCorte, cuenta.getId(), fila.getFechaActual(), fechaCorte);
        }
        return fila;
    }
}
