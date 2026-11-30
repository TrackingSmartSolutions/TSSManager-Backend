package com.tss.tssmanager_backend.service;

import com.tss.tssmanager_backend.dto.PagoMasivoEstadoDTO;
import com.tss.tssmanager_backend.dto.PagoMasivoRequestDTO;
import com.tss.tssmanager_backend.dto.PagoMasivoResumenDTO;
import com.tss.tssmanager_backend.entity.CuentaPorPagar;
import com.tss.tssmanager_backend.enums.TarifaSimEnum;
import com.tss.tssmanager_backend.repository.CuentaPorPagarRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * TSS-008: pago masivo de las CxP de SIM M2M o Movistar.
 *
 * <ul>
 *   <li>Incluye las CxP Pendientes, En proceso (solo su saldo) y Vencidas de la categoría con fecha
 *       hasta el próximo día de corte F; nunca las de periodos posteriores.</li>
 *   <li>Cada CxP se paga con {@link CuentaPorPagarService#marcarComoPagada}, así que genera su transacción
 *       individual y dispara la renovación de TSS-001.</li>
 *   <li>Todo o nada: el lote corre en una sola transacción (una conexión del pool). Si una CxP falla se
 *       revierte todo y el estado informa cuál falló y por qué.</li>
 *   <li>Siempre en segundo plano, en un único hilo: solo puede correr un lote a la vez en todo el sistema.</li>
 * </ul>
 */
@Service
public class PagoMasivoCxPService {

    private static final Logger logger = LoggerFactory.getLogger(PagoMasivoCxPService.class);
    private static final ZoneId ZONA_MX = ZoneId.of("America/Mexico_City");

    /** Los botones aparecen cuando faltan este número de días o menos para la fecha de corte. */
    public static final int DIAS_VISIBLE = 5;
    private static final int TIMEOUT_TRANSACCION_SEG = 900;
    private static final List<String> ORDEN_ESTATUS = List.of("Vencida", "En proceso", "Pendiente");

    /** Error que el controlador responde como 409 (lote en curso o selección cambiada). */
    public static class ConflictoPagoMasivoException extends RuntimeException {
        public ConflictoPagoMasivoException(String mensaje) {
            super(mensaje);
        }
    }

    @Autowired
    private CuentaPorPagarRepository cuentaPorPagarRepository;

    @Autowired
    private CuentaPorPagarService cuentaPorPagarService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    @Lazy
    private CalendarioService calendarioService;

    /** Categoría que se está pagando, o null. Garantiza un solo lote a la vez. */
    private final AtomicReference<String> categoriaEnCurso = new AtomicReference<>();
    private final Map<String, PagoMasivoEstadoDTO> estados = new ConcurrentHashMap<>();
    private final AtomicLong secuenciaEjecucion = new AtomicLong();

    /** Un solo hilo y sin cola: un segundo lote se rechaza en lugar de esperar. */
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS, new SynchronousQueue<>(),
            r -> {
                Thread t = new Thread(r, "pago-masivo-cxp");
                t.setDaemon(false);
                return t;
            });

    @PreDestroy
    public void detener() {
        executor.shutdown();
    }

    public TarifaSimEnum tarifaDeCategoria(String categoria) {
        if (categoria == null) {
            throw new IllegalArgumentException("La categoría es obligatoria");
        }
        return Arrays.stream(TarifaSimEnum.values())
                .filter(TarifaSimEnum::tieneDiaCorte)
                .filter(t -> t.getCategoria().equalsIgnoreCase(categoria.trim()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Categoría no válida para pago masivo: " + categoria));
    }

    @Transactional(readOnly = true)
    public PagoMasivoResumenDTO resumen(String categoria) {
        TarifaSimEnum tarifa = tarifaDeCategoria(categoria);
        LocalDate hoy = LocalDate.now(ZONA_MX);
        LocalDate fechaCorte = tarifa.proximoCorteDesde(hoy);
        List<CuentaPorPagar> cuentas = cuentaPorPagarRepository.findPorPagarPorTarifaHasta(tarifa, fechaCorte);

        PagoMasivoResumenDTO dto = new PagoMasivoResumenDTO();
        dto.setCategoria(tarifa.getCategoria());
        dto.setTarifa(tarifa.name());
        dto.setEtiquetaTarifa(tarifa.getEtiqueta());
        dto.setFechaCorte(fechaCorte);
        dto.setDiasRestantes(ChronoUnit.DAYS.between(hoy, fechaCorte));
        dto.setNumCuentas(cuentas.size());
        dto.setNumSims((int) cuentas.stream().map(c -> c.getSim().getId()).distinct().count());
        dto.setIdsCuentas(cuentas.stream().map(CuentaPorPagar::getId).collect(Collectors.toList()));

        BigDecimal total = BigDecimal.ZERO;
        for (String estatus : ORDEN_ESTATUS) {
            List<CuentaPorPagar> delEstatus = cuentas.stream()
                    .filter(c -> estatus.equals(c.getEstatus()))
                    .collect(Collectors.toList());
            BigDecimal monto = delEstatus.stream()
                    .map(PagoMasivoCxPService::montoAPagar)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            if (!delEstatus.isEmpty()) {
                dto.getPorEstatus().add(new PagoMasivoResumenDTO.LineaEstatus(estatus, delEstatus.size(), monto));
            }
            total = total.add(monto);
        }
        dto.setTotal(total);
        dto.setVisible(dto.getDiasRestantes() <= DIAS_VISIBLE && !cuentas.isEmpty());
        dto.setEnCurso(tarifa.getCategoria().equals(categoriaEnCurso.get()));
        return dto;
    }

    /**
     * Valida y lanza el lote en segundo plano. Responde de inmediato con el estado EN_CURSO.
     */
    public PagoMasivoEstadoDTO iniciar(PagoMasivoRequestDTO request, Integer usuarioId) {
        TarifaSimEnum tarifa = tarifaDeCategoria(request.getCategoria());
        String categoria = tarifa.getCategoria();
        if (request.getFechaPago() == null) {
            throw new IllegalArgumentException("La fecha de pago es obligatoria");
        }
        if (request.getFormaPago() == null || request.getFormaPago().isBlank()) {
            throw new IllegalArgumentException("La forma de pago es obligatoria");
        }

        LocalDate hoy = LocalDate.now(ZONA_MX);
        LocalDate fechaCorte = tarifa.proximoCorteDesde(hoy);
        long diasRestantes = ChronoUnit.DAYS.between(hoy, fechaCorte);
        if (diasRestantes > DIAS_VISIBLE) {
            throw new IllegalArgumentException("El pago masivo de " + categoria + " se habilita " + DIAS_VISIBLE
                    + " días antes del corte (" + fechaCorte + ")");
        }

        Set<Integer> idsEsperados = request.getIdsCuentas() != null
                ? new HashSet<>(request.getIdsCuentas()) : Set.of();
        Set<Integer> idsActuales = cuentaPorPagarRepository.findPorPagarPorTarifaHasta(tarifa, fechaCorte).stream()
                .map(CuentaPorPagar::getId)
                .collect(Collectors.toSet());
        if (idsActuales.isEmpty()) {
            throw new IllegalArgumentException("No hay cuentas por pagar de " + categoria + " hasta el " + fechaCorte);
        }
        if (!idsActuales.equals(idsEsperados)) {
            throw new ConflictoPagoMasivoException(
                    "La selección de cuentas cambió desde que se abrió el modal. Vuelve a abrirlo para revisar.");
        }

        if (!categoriaEnCurso.compareAndSet(null, categoria)) {
            throw new ConflictoPagoMasivoException(
                    "Ya hay un pago masivo de " + categoriaEnCurso.get() + " en curso. Espera a que termine.");
        }

        PagoMasivoEstadoDTO estado = new PagoMasivoEstadoDTO();
        estado.setCategoria(categoria);
        estado.setEstado(PagoMasivoEstadoDTO.Estado.EN_CURSO);
        estado.setIdEjecucion(secuenciaEjecucion.incrementAndGet());
        estado.setFechaCorte(fechaCorte);
        estado.setTotal(idsEsperados.size());
        estado.setInicio(LocalDateTime.now(ZONA_MX));
        estados.put(categoria, estado);

        Runnable tarea = () -> ejecutar(tarifa, fechaCorte, idsEsperados, request.getFechaPago(),
                request.getFormaPago(), usuarioId, estado);
        try {
            // Copia el usuario autenticado al hilo del lote para que la auditoría lo registre
            executor.execute(new DelegatingSecurityContextRunnable(tarea, SecurityContextHolder.getContext()));
        } catch (RejectedExecutionException e) {
            estados.remove(categoria);
            categoriaEnCurso.set(null);
            throw new ConflictoPagoMasivoException("Ya hay un pago masivo en curso. Espera a que termine.");
        }

        logger.info("Pago masivo {} iniciado (ejecución {}): {} CxP hasta {}, usuario {}",
                categoria, estado.getIdEjecucion(), idsEsperados.size(), fechaCorte, usuarioId);
        synchronized (estado) {
            return estado.copia();
        }
    }

    public PagoMasivoEstadoDTO estado(String categoria) {
        String clave = tarifaDeCategoria(categoria).getCategoria();
        PagoMasivoEstadoDTO estado = estados.get(clave);
        if (estado == null) {
            PagoMasivoEstadoDTO vacio = new PagoMasivoEstadoDTO();
            vacio.setCategoria(clave);
            return vacio;
        }
        synchronized (estado) {
            return estado.copia();
        }
    }

    private void ejecutar(TarifaSimEnum tarifa, LocalDate fechaCorte, Set<Integer> idsEsperados,
                          LocalDate fechaPago, String formaPago, Integer usuarioId, PagoMasivoEstadoDTO estado) {
        String categoria = tarifa.getCategoria();
        AtomicReference<CuentaPorPagar> cuentaActual = new AtomicReference<>();
        TransactionTemplate transaccion = new TransactionTemplate(transactionManager);
        transaccion.setTimeout(TIMEOUT_TRANSACCION_SEG);

        try {
            Integer generadas = transaccion.execute(status -> {
                List<CuentaPorPagar> cuentas = cuentaPorPagarRepository.findPorPagarPorTarifaHasta(tarifa, fechaCorte);
                Set<Integer> ids = cuentas.stream().map(CuentaPorPagar::getId).collect(Collectors.toSet());
                if (!ids.equals(idsEsperados)) {
                    throw new IllegalStateException("La selección de cuentas cambió antes de iniciar el pago");
                }

                BigDecimal suma = BigDecimal.ZERO;
                int procesadas = 0;
                for (CuentaPorPagar cuenta : cuentas) {
                    cuentaActual.set(cuenta);
                    BigDecimal monto = montoAPagar(cuenta);
                    cuentaPorPagarService.marcarComoPagada(cuenta.getId(), fechaPago, monto, formaPago,
                            usuarioId, false, null, fechaPago);
                    suma = suma.add(monto);
                    procesadas++;
                    synchronized (estado) {
                        estado.setProcesadas(procesadas);
                    }
                }
                cuentaActual.set(null);
                synchronized (estado) {
                    estado.setMontoTotal(suma);
                }
                // Lo que quede abierto con fecha <= F lo generó la renovación de este lote (D3)
                return cuentaPorPagarRepository.findPorPagarPorTarifaHasta(tarifa, fechaCorte).size();
            });

            synchronized (estado) {
                estado.setGeneradasPendientesEnPeriodo(generadas != null ? generadas : 0);
                estado.setEstado(PagoMasivoEstadoDTO.Estado.COMPLETADO);
                estado.setFin(LocalDateTime.now(ZONA_MX));
            }
            logger.info("Pago masivo {} completado (ejecución {}): {} CxP, total {}, generadas en el periodo {}",
                    categoria, estado.getIdEjecucion(), estado.getProcesadas(), estado.getMontoTotal(),
                    estado.getGeneradasPendientesEnPeriodo());
        } catch (Exception e) {
            CuentaPorPagar fallida = cuentaActual.get();
            synchronized (estado) {
                estado.setEstado(PagoMasivoEstadoDTO.Estado.FALLIDO);
                estado.setFin(LocalDateTime.now(ZONA_MX));
                estado.setMontoTotal(BigDecimal.ZERO);
                estado.setErrorMotivo(motivo(e));
                if (fallida != null) {
                    estado.setErrorCuentaId(fallida.getId());
                    estado.setErrorFolio(fallida.getFolio());
                    estado.setErrorNumeroSim(fallida.getSim() != null ? fallida.getSim().getNumero() : null);
                }
            }
            logger.error("Pago masivo {} FALLIDO (ejecución {}); no se pagó ninguna cuenta. CxP {}: {}",
                    categoria, estado.getIdEjecucion(), fallida != null ? fallida.getId() : "-", motivo(e), e);
        } finally {
            categoriaEnCurso.set(null);
            try {
                calendarioService.invalidarCacheCalendario();
            } catch (Exception e) {
                logger.warn("No se pudo invalidar la caché del calendario tras el pago masivo", e);
            }
        }
    }

    /** En las CxP "En proceso" se liquida solo el saldo pendiente. */
    private static BigDecimal montoAPagar(CuentaPorPagar cuenta) {
        return cuenta.getSaldoPendiente() != null ? cuenta.getSaldoPendiente() : cuenta.getMonto();
    }

    private static String motivo(Throwable e) {
        Throwable raiz = e;
        while (raiz.getCause() != null && raiz.getCause() != raiz) {
            raiz = raiz.getCause();
        }
        String mensaje = raiz.getMessage() != null ? raiz.getMessage() : raiz.getClass().getSimpleName();
        if (raiz != e && e.getMessage() != null && !e.getMessage().contains(mensaje)) {
            return e.getMessage() + " (" + mensaje + ")";
        }
        return mensaje;
    }
}
