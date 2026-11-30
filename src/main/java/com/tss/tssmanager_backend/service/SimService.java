package com.tss.tssmanager_backend.service;

import com.tss.tssmanager_backend.dto.SimDTO;
import com.tss.tssmanager_backend.entity.*;
import com.tss.tssmanager_backend.enums.*;
import com.tss.tssmanager_backend.repository.*;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class SimService {

    @Autowired
    private SimRepository simRepository;

    @Autowired
    private EquipoRepository equipoRepository;

    @Autowired
    private HistorialSaldosSimRepository historialSaldosSimRepository;

    @Autowired
    private TransaccionService transaccionService;

    @Autowired
    private TransaccionRepository transaccionRepository;

    @Autowired
    private CategoriaTransaccionesRepository categoriaRepository;

    @Autowired
    private CuentasTransaccionesRepository cuentaRepository;

    @Autowired
    private EmpresaRepository empresaRepository;

    @Autowired
    private CuentaPorPagarRepository cuentaPorPagarRepository;

    @Autowired
    private CuentaPorPagarService cuentaPorPagarService;

    private static final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(SimService.class);

    private static final java.time.ZoneId ZONA_MX = java.time.ZoneId.of("America/Mexico_City");

    private boolean compararBigDecimal(BigDecimal a, BigDecimal b) {
        if (a == null && b == null) return false;
        if (a == null || b == null) return true;
        return a.compareTo(b) != 0;
    }

    @Transactional
    public Sim guardarSim(Sim sim) {

        boolean esSimNueva = sim.getId() == null;
        if (existeNumeroSim(sim.getNumero(), sim.getId())) {
            throw new IllegalStateException("Ya existe una SIM con este número");
        }
        if (sim.getResponsable() == ResponsableSimEnum.CLIENTE) {
            sim.setGrupo(99);
            sim.setVigencia(null);
            sim.setRecarga(null);
            sim.setContrasena(null);
            sim.setPrincipal(PrincipalSimEnum.NO);
        } else {
            if (sim.getId() != null) {
                Sim simExistente = simRepository.findById(sim.getId())
                        .orElseThrow(() -> new EntityNotFoundException("SIM no encontrada."));

                TarifaSimEnum tarifaNueva = sim.getTarifa();
                boolean saleDeGrupoFijo = simExistente.getTarifa().tieneGrupoFijo()
                        && !tarifaNueva.tieneGrupoFijo();

                if (tarifaNueva.tieneGrupoFijo()) {
                    sim.setGrupo(tarifaNueva.getGrupoFijo());
                    sim.setPrincipal(PrincipalSimEnum.NO);

                } else if (saleDeGrupoFijo) {
                    if (sim.getPrincipal() == PrincipalSimEnum.SI) {
                        sim.setGrupo(generarNuevoGrupo());
                    } else {
                        Integer grupoDestino = sim.getGrupo();
                        if (grupoDestino == null || TarifaSimEnum.gruposReservados().contains(grupoDestino)) {
                            throw new IllegalStateException(
                                    "Al cambiar desde la tarifa " + simExistente.getTarifa().getEtiqueta() +
                                            " debe seleccionar un grupo destino válido o marcar la SIM como principal.");
                        }
                        validarEspacioEnGrupo(grupoDestino, sim.getId());
                        sim.setGrupo(grupoDestino);
                    }

                } else {
                    // Si cambia de NO principal a SI principal, generar nuevo grupo
                    if (simExistente.getPrincipal() == PrincipalSimEnum.NO &&
                            sim.getPrincipal() == PrincipalSimEnum.SI) {
                        sim.setGrupo(generarNuevoGrupo());
                    }
                    else if (simExistente.getPrincipal() == PrincipalSimEnum.SI &&
                            sim.getPrincipal() == PrincipalSimEnum.NO) {
                        if (sim.getGrupo() == null) {
                            throw new IllegalStateException("Debe especificar un grupo para SIM no principal.");
                        }
                        Long nonPrincipalCount = simRepository.countNonPrincipalesByGrupoExcluding(sim.getGrupo(), sim.getId());
                        if (nonPrincipalCount >= 5) {
                            throw new IllegalStateException("El grupo seleccionado ya tiene el máximo de 5 SIMs no principales.");
                        }
                    }
                    else if (sim.getPrincipal() == PrincipalSimEnum.SI) {
                        sim.setGrupo(simExistente.getGrupo());
                    }
                    else if (sim.getPrincipal() == PrincipalSimEnum.NO && sim.getGrupo() != null) {
                        Long nonPrincipalCount = simRepository.countNonPrincipalesByGrupoExcluding(sim.getGrupo(), sim.getId());
                        if (nonPrincipalCount >= 5) {
                            throw new IllegalStateException("El grupo seleccionado ya tiene el máximo de 5 SIMs no principales.");
                        }
                    }
                }
            } else {
                // Tarifas con grupo fijo: M2M (grupo 0) y Movistar (grupo 98)
                if (sim.getTarifa().tieneGrupoFijo()) {
                    sim.setGrupo(sim.getTarifa().getGrupoFijo());
                    sim.setPrincipal(PrincipalSimEnum.NO);
                } else if (sim.getPrincipal() == PrincipalSimEnum.SI) {
                    sim.setGrupo(generarNuevoGrupo());
                } else if (sim.getGrupo() != null) {
                    // Validar espacio en el grupo para SIM no principal
                    Long principalCount = simRepository.countPrincipalesByGrupo(sim.getGrupo());
                    Long nonPrincipalCount = simRepository.countNonPrincipalesByGrupo(sim.getGrupo());

                    // Para SIM NO principal, solo validar:
                    // 1. Que no exceda el límite de 5 SIMs no principales
                    // 2. Que el total no exceda 6 SIMs (1 principal + 5 no principales)
                    if (nonPrincipalCount >= 5) {
                        throw new IllegalStateException("El grupo seleccionado ya tiene el máximo de 5 SIMs no principales.");
                    }
                    if (principalCount + nonPrincipalCount >= 6) {
                        throw new IllegalStateException("El grupo seleccionado ya tiene el máximo de 6 SIMs.");
                    }
                } else {
                    throw new IllegalStateException("Debe especificar un grupo para SIM no principal.");
                }
            }

            // Establecer valores por defecto para SIMs de TSS
            if (sim.getVigencia() == null) {
                LocalDate hoy = LocalDate.now(ZONA_MX);
                // TSS-001: alta de M2M/Movistar sin vigencia → día de corte del mes siguiente al registro
                LocalDate vigenciaDefault = (esSimNueva && sim.getTarifa().tieneDiaCorte())
                        ? sim.getTarifa().corteMesSiguiente(hoy)
                        : hoy;
                sim.setVigencia(Date.valueOf(vigenciaDefault));
            }
            if (sim.getRecarga() == null) {
                sim.setRecarga(sim.getTarifa().getRecargaDefault());
            }
            if (sim.getContrasena() == null || sim.getContrasena().trim().isEmpty()) {
                sim.setContrasena("tss2025");
            }
        }

        Integer equipoAnteriorId = null;
        BigDecimal recargaAnterior = null;
        Date vigenciaAnterior = null;
        TarifaSimEnum tarifaAnterior = null;

        if (!esSimNueva && sim.getId() != null) {
            Sim simAnterior = simRepository.findById(sim.getId()).orElse(null);
            if (simAnterior != null) {
                equipoAnteriorId = simAnterior.getEquipo() != null ? simAnterior.getEquipo().getId() : null;
                recargaAnterior = simAnterior.getRecarga();
                vigenciaAnterior = simAnterior.getVigencia();
                tarifaAnterior = simAnterior.getTarifa();
            }
        }

        Sim savedSim = simRepository.save(sim);

        if (savedSim.getResponsable() == ResponsableSimEnum.TSS &&
                savedSim.getTarifa() == TarifaSimEnum.POR_SEGUNDO &&
                savedSim.getEquipo() != null) {

            Equipo equipoVinculado = savedSim.getEquipo();
            BigDecimal recargaActual = savedSim.getRecarga();

            if (equipoVinculado.getEstatus() == EstatusEquipoEnum.EXPIRADO) {
                if (esSimNueva && (recargaActual == null || recargaActual.compareTo(new BigDecimal("10.00")) != 0)) {
                    savedSim.setRecarga(new BigDecimal("10.00"));
                    savedSim = simRepository.save(savedSim);

                    try {
                        cuentaPorPagarRepository.actualizarMontoPorSim(savedSim.getId(), new BigDecimal("10.00"));
                    } catch (Exception e) {
                        logger.error("Error actualizando cuentas por pagar de la SIM {}", savedSim.getId(), e);
                    }
                }
            }
            else if (equipoVinculado.getEstatus() == EstatusEquipoEnum.ACTIVO ||
                    equipoVinculado.getEstatus() == EstatusEquipoEnum.INACTIVO) {
                if (esSimNueva && (recargaActual == null || recargaActual.compareTo(new BigDecimal("50.00")) != 0)) {
                    savedSim.setRecarga(new BigDecimal("50.00"));
                    savedSim = simRepository.save(savedSim);

                    try {
                        cuentaPorPagarRepository.actualizarMontoPorSim(savedSim.getId(), new BigDecimal("50.00"));
                    } catch (Exception e) {
                        logger.error("Error actualizando cuentas por pagar de la SIM {}", savedSim.getId(), e);
                    }
                }
            }
        }

        if (savedSim.getEquipo() != null) {
            logger.debug("Vinculando equipo con IMEI {} a SIM con ID {}", savedSim.getEquipo().getImei(), savedSim.getId());
        } else if (savedSim.getId() != null && sim.getEquipo() == null) {
            logger.debug("Desvinculando equipo de SIM con ID {}", savedSim.getId());
        }

        if (savedSim.getResponsable() == ResponsableSimEnum.TSS && esSimNueva) {
            try {
                crearTransaccionAutomatica(savedSim);
            } catch (Exception e) {
                logger.error("Error al crear transacción automática para SIM {}", savedSim.getNumero(), e);
                throw new RuntimeException("Error crítico al crear transacción automática: " + e.getMessage(), e);
            }
        }
        if (savedSim.getResponsable() == ResponsableSimEnum.TSS && !esSimNueva) {
            try {
                Integer equipoNuevoId = savedSim.getEquipo() != null ? savedSim.getEquipo().getId() : null;
                BigDecimal recargaNueva = savedSim.getRecarga();
                Date vigenciaNueva = savedSim.getVigencia();

                // Comparar con los valores anteriores capturados ANTES de guardar
                boolean cambioEquipo = !Objects.equals(equipoAnteriorId, equipoNuevoId);
                boolean cambioRecarga = compararBigDecimal(recargaAnterior, recargaNueva);
                boolean cambioVigencia = !Objects.equals(vigenciaAnterior, vigenciaNueva);
                boolean cambioTarifa = tarifaAnterior != null && tarifaAnterior != savedSim.getTarifa();

                if (cambioTarifa) {
                    actualizarCategoriaPorCambioTarifa(savedSim);
                }

                if (cambioEquipo || cambioRecarga || cambioVigencia || cambioTarifa) {
                    // Verificar si se desvinculó el equipo
                    if (cambioEquipo && equipoAnteriorId != null && equipoNuevoId == null) {
                        logger.info("SIM {} desvinculada de equipo: sus cuentas por pagar pasan a la cuenta BN", savedSim.getNumero());
                    }

                    actualizarCuentasPorPagarExistentes(savedSim, cambioVigencia);
                } else {
                    logger.debug("SIM {}: sin cambios relevantes para sus cuentas por pagar", savedSim.getNumero());
                }
            } catch (Exception e) {
                logger.error("FALLO al sincronizar cuentas por pagar de la SIM {} (id {}). " +
                                "La SIM se guardó pero sus cuentas por pagar pueden requerir revisión manual.",
                        savedSim.getNumero(), savedSim.getId(), e);
            }
        }
        limpiarCacheSims();

        return savedSim;
    }

    @CacheEvict(value = {"gruposDisponibles", "simsDisponibles"}, allEntries = true)
    public void limpiarCacheSims() {
        System.out.println("Cache de SIMs y grupos disponibles limpiado");
    }

    private void crearTransaccionAutomatica(Sim sim) {
        try {
            // Determinar la descripción de la categoría según la tarifa
            String nombreCuenta = "AG";
            if (sim.getEquipo() != null) {
                // Primero verificar si tiene clienteId
                if (sim.getEquipo().getClienteId() != null) {
                    try {
                        Optional<Empresa> empresaOpt = empresaRepository.findById(sim.getEquipo().getClienteId());
                        if (empresaOpt.isPresent()) {
                            nombreCuenta = empresaOpt.get().getNombre();
                        }
                    } catch (Exception e) {
                        System.err.println("Error obteniendo empresa por clienteId: " + e.getMessage());
                        nombreCuenta = "AG";
                    }
                }
                // Si no tiene clienteId pero sí clienteDefault, usar el clienteDefault
                else if (sim.getEquipo().getClienteDefault() != null) {
                    nombreCuenta = sim.getEquipo().getClienteDefault();
                }
            } else {
                System.out.println("SIM sin equipo vinculado, usando cuenta por defecto: AG");
            }

            // TELCEL, M2M o MOVISTAR según la tarifa
            String descripcionCategoria = sim.getTarifa().getCategoria();
            Optional<CategoriaTransacciones> categoriaOpt = categoriaRepository.findByDescripcionIgnoreCase(descripcionCategoria);
            CategoriaTransacciones categoria;

            if (categoriaOpt.isPresent()) {
                categoria = categoriaOpt.get();
            } else {
                categoria = new CategoriaTransacciones();
                categoria.setTipo(com.tss.tssmanager_backend.enums.TipoTransaccionEnum.GASTO);
                categoria.setDescripcion(descripcionCategoria);
                categoria = categoriaRepository.save(categoria);
            }

            CuentasTransacciones cuentaTransaccion = buscarOCrearCuentaConCategoria(nombreCuenta, categoria);
            BigDecimal monto = sim.getRecarga() != null ? sim.getRecarga() : sim.getTarifa().getRecargaDefault();
            // Obtener fecha de pago basada en la vigencia de la SIM
            LocalDate fechaPago;
            if (sim.getVigencia() != null) {
                fechaPago = sim.getVigencia().toLocalDate();
            } else {
                fechaPago = LocalDate.now().plusDays(30);
            }
            // Crear la transacción
            Transaccion transaccion = new Transaccion();
            transaccion.setFecha(LocalDate.now(java.time.ZoneId.of("America/Mexico_City")));
            transaccion.setTipo(com.tss.tssmanager_backend.enums.TipoTransaccionEnum.GASTO);
            transaccion.setCategoria(categoria);
            transaccion.setCuenta(cuentaTransaccion);
            transaccion.setEsquema(EsquemaTransaccionEnum.MENSUAL);
            transaccion.setNumeroPagos(1);
            transaccion.setFechaPago(fechaPago);
            transaccion.setMonto(monto);
            transaccion.setFormaPago("28");
            transaccion.setNotas("Transacción automática para SIM");

            transaccionService.agregarTransaccion(transaccion);
            // Pausa pequeña para asegurar que la transacción se haya guardado completamente
            Thread.sleep(100);

            // Buscar las cuentas por pagar creadas
            List<CuentaPorPagar> cuentasCreadas = cuentaPorPagarRepository.findByTransaccionId(transaccion.getId());
            if (cuentasCreadas.isEmpty()) {
                System.err.println("ALERTA: No se encontraron cuentas por pagar para la transacción " + transaccion.getId());
                throw new RuntimeException("No se generaron cuentas por pagar para la transacción");
            }

            // Asociar cada cuenta por pagar a la SIM
            for (CuentaPorPagar cuenta : cuentasCreadas) {
                cuenta.setSim(sim);
                cuentaPorPagarRepository.save(cuenta);
            }

        } catch (Exception e) {
            System.err.println("=== ERROR en crearTransaccionAutomatica para SIM: " + sim.getNumero() + " ===");
            System.err.println("Mensaje de error: " + e.getMessage());
            e.printStackTrace();
            System.err.println("=== FIN ERROR ===");
            throw new RuntimeException("Error crítico en creación de transacción automática: " + e.getMessage(), e);
        }
    }

    private CuentasTransacciones buscarOCrearCuentaConCategoria(String nombreCuenta, CategoriaTransacciones categoria) {
        // Buscar cuentas por nombre y categoría específica
        List<CuentasTransacciones> cuentasExistentes = cuentaRepository.findByNombreAndCategoria_Id(nombreCuenta, categoria.getId());

        if (!cuentasExistentes.isEmpty()) {
            return cuentasExistentes.get(0);
        }

        // Si no existe, crear nueva cuenta con la categoría correcta
        CuentasTransacciones nuevaCuenta = new CuentasTransacciones();
        nuevaCuenta.setNombre(nombreCuenta);
        nuevaCuenta.setCategoria(categoria);

        return cuentaRepository.save(nuevaCuenta);
    }

    /**
     * @param cambioVigencia true si el usuario cambió la vigencia. Solo entonces se mueve la fecha de las
     *                       CxP abiertas; editar otros datos (recarga, equipo, tarifa) no toca fechas (TSS-001).
     */
    private void actualizarCuentasPorPagarExistentes(Sim sim, boolean cambioVigencia) {
        List<CuentaPorPagar> cuentasExistentes = cuentaPorPagarRepository.findBySimId(sim.getId());

        String nuevoNombreCuenta;
        if (sim.getEquipo() != null) {
            nuevoNombreCuenta = determinarNombreCuenta(sim.getEquipo());
        } else {
            nuevoNombreCuenta = "BN";
        }

        Set<Integer> transaccionesProcesadas = new HashSet<>();
        for (CuentaPorPagar cuenta : cuentasExistentes) {
            Transaccion transaccion = cuenta.getTransaccion();
            if (transaccion == null || transaccion.getId() == null) continue;
            if (!transaccionesProcesadas.add(transaccion.getId())) continue;

            String nombreTx = transaccion.getCuenta() != null ? transaccion.getCuenta().getNombre() : "";
            if (!nuevoNombreCuenta.equals(nombreTx)) {
                CuentasTransacciones nuevaCuenta = buscarOCrearCuentaConCategoria(
                        nuevoNombreCuenta, transaccion.getCategoria());
                transaccion.setCuenta(nuevaCuenta);
                transaccionRepository.save(transaccion);
            }
        }

        for (CuentaPorPagar cuenta : cuentasExistentes) {
            if ("Pagado".equals(cuenta.getEstatus())) {
                continue;
            }

            if (sim.getRecarga() != null) {
                BigDecimal montoAnterior = cuenta.getMonto();
                if (montoAnterior == null || sim.getRecarga().compareTo(montoAnterior) != 0) {
                    Transaccion transaccion = cuenta.getTransaccion();
                    transaccion.setMonto(sim.getRecarga());
                    transaccionRepository.save(transaccion);

                    BigDecimal montoPagado = cuenta.getMontoPagado() != null ? cuenta.getMontoPagado() : BigDecimal.ZERO;
                    BigDecimal nuevoSaldo = sim.getRecarga().subtract(montoPagado);

                    cuenta.setMonto(sim.getRecarga());
                    cuenta.setSaldoPendiente(nuevoSaldo);

                    if (nuevoSaldo.compareTo(BigDecimal.ZERO) <= 0) {
                        cuenta.setEstatus("Pagado");
                    } else if (montoPagado.compareTo(BigDecimal.ZERO) > 0) {
                        cuenta.setEstatus("En proceso");
                    }
                }
            }

            if (cambioVigencia && sim.getVigencia() != null) {
                LocalDate fechaAnterior = cuenta.getFechaPago();
                LocalDate nuevaFecha = sim.getVigencia().toLocalDate();
                if (!nuevaFecha.equals(fechaAnterior)) {
                    cuenta.setFechaPago(nuevaFecha);
                }
            }

            String nombreCuentaActual = cuenta.getCuenta() != null ? cuenta.getCuenta().getNombre() : "";
            if (!nuevoNombreCuenta.equals(nombreCuentaActual)) {
                CuentasTransacciones nuevaCuenta = buscarOCrearCuentaConCategoria(
                        nuevoNombreCuenta, cuenta.getTransaccion().getCategoria());
                cuenta.setCuenta(nuevaCuenta);

                String nuevoFolio = nuevoNombreCuenta + "-" + String.format("%02d", cuenta.getNumeroPago());
                cuenta.setFolio(nuevoFolio);
            }

            cuentaPorPagarRepository.save(cuenta);
        }
    }

    private void actualizarCategoriaPorCambioTarifa(Sim sim) {
        String descripcionCategoria = sim.getTarifa().getCategoria();

        CategoriaTransacciones categoria = categoriaRepository
                .findByDescripcionIgnoreCase(descripcionCategoria)
                .orElseGet(() -> {
                    CategoriaTransacciones nueva = new CategoriaTransacciones();
                    nueva.setTipo(com.tss.tssmanager_backend.enums.TipoTransaccionEnum.GASTO);
                    nueva.setDescripcion(descripcionCategoria);
                    return categoriaRepository.save(nueva);
                });

        // Solo cuentas NO pagadas (Pendiente / En proceso)
        List<CuentaPorPagar> cuentas = cuentaPorPagarRepository.findCuentasPendientesPorSim(sim.getId());
        if (cuentas.isEmpty()) {
            return;
        }

        String nombreCuenta = (sim.getEquipo() != null)
                ? determinarNombreCuenta(sim.getEquipo())
                : "BN";

        CuentasTransacciones cuentaDestino = buscarOCrearCuentaConCategoria(nombreCuenta, categoria);

        Set<Integer> transaccionesProcesadas = new HashSet<>();
        for (CuentaPorPagar cpp : cuentas) {
            Transaccion tx = cpp.getTransaccion();
            if (tx != null && tx.getId() != null && transaccionesProcesadas.add(tx.getId())) {
                tx.setCategoria(categoria);
                tx.setCuenta(cuentaDestino);
                transaccionRepository.save(tx);
            }

            cpp.setCuenta(cuentaDestino);
            cpp.setFolio(nombreCuenta + "-" + String.format("%02d", cpp.getNumeroPago()));
            cuentaPorPagarRepository.save(cpp);
        }
    }

    private String determinarNombreCuenta(Equipo equipo) {
        String nombreCuenta = "AG";

        if (equipo.getClienteId() != null) {
            try {
                Optional<Empresa> empresaOpt = empresaRepository.findById(equipo.getClienteId());
                if (empresaOpt.isPresent()) {
                    nombreCuenta = empresaOpt.get().getNombre();
                }
            } catch (Exception e) {
                System.err.println("Error obteniendo empresa por clienteId: " + e.getMessage());
                nombreCuenta = "AG";
            }
        }
        else if (equipo.getClienteDefault() != null) {
            nombreCuenta = equipo.getClienteDefault();
        }

        return nombreCuenta;
    }

    @Cacheable(value = "gruposDisponibles", unless = "#result.isEmpty()")
    public List<Integer> obtenerGruposDisponibles() {
        return obtenerGruposDisponiblesOptimizado();
    }


    public List<Integer> obtenerTodosLosGrupos() {
        return simRepository.findAllGroupsForFilter();
    }

    public List<SimDTO> obtenerTodasLasSimsConFiltros(Integer grupo, String numero) {
        // Usar la nueva consulta optimizada
        List<Object[]> results = simRepository.findSimsOptimizedWithLimit(grupo, numero);

        List<SimDTO> content = results.stream()
                .map(this::convertFromOptimizedQuery)
                .collect(Collectors.toList());

        return content;
    }

    @Transactional(readOnly = true)
    public String obtenerUltimoSaldoParaSim(Integer simId, TarifaSimEnum tarifa) {
        try {
            HistorialSaldosSim ultimoSaldo = obtenerUltimoSaldo(simId);
            if (ultimoSaldo == null) return "Sin registros";

            if (tarifa.usaSaldo() && ultimoSaldo.getSaldoActual() != null) {
                return "$" + ultimoSaldo.getSaldoActual().toString();
            } else if (tarifa.usaDatos() && ultimoSaldo.getDatos() != null) {
                return ultimoSaldo.getDatos().intValue() + " MB";
            }
            return "N/A";
        } catch (Exception e) {
            return "Error";
        }
    }

    public List<SimDTO> obtenerTodasLasSims() {
        List<Object[]> results = simRepository.findAllWithEquipoNative();
        return results.stream()
                .map(this::convertFromNativeQuery)
                .collect(Collectors.toList());
    }

    private SimDTO convertFromNativeQuery(Object[] row) {
        SimDTO dto = new SimDTO();
        // Mapear campos básicos de SIM
        dto.setId((Integer) row[0]);
        dto.setNumero((String) row[1]);
        dto.setTarifa(TarifaSimEnum.valueOf((String) row[2]));
        dto.setVigencia((Date) row[3]);
        dto.setRecarga((BigDecimal) row[4]);
        dto.setResponsable(ResponsableSimEnum.valueOf((String) row[5]));
        dto.setPrincipal(PrincipalSimEnum.valueOf((String) row[6]));
        dto.setGrupo((Integer) row[7]);
        dto.setContrasena((String) row[9]);

        // Mapear equipo si existe
        if (row[10] != null) { // equipo_imei
            dto.setEquipoImei((String) row[10]);
            dto.setEquipoNombre((String) row[11]);
        }

        return dto;
    }

    public Optional<SimDTO> obtenerSimPorId(Integer id) {
        return simRepository.findById(id)
                .map(this::convertToDTO);
    }

    @Transactional
    public void eliminarSim(Integer id) {
        Sim sim = simRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("SIM no encontrada."));

        if (sim.getEquipo() != null) {
            throw new IllegalStateException("No se puede eliminar la SIM porque está vinculada a un equipo.");
        }
        try {
            cuentaPorPagarService.eliminarCuentasPendientesPorSim(id);
        } catch (Exception e) {
            System.err.println("Error al eliminar cuentas por pagar para SIM " + sim.getNumero() + ": " + e.getMessage());
        }
        historialSaldosSimRepository.deleteBySimNumero(sim.getNumero());
        simRepository.delete(sim);

    }

    @Cacheable(value = "simsDisponibles", unless = "#result.isEmpty()")
    public List<SimDTO> obtenerSimsDisponibles() {
        return simRepository.findAvailableSims().stream()
                .map(this::convertToDTO)
                .collect(Collectors.toList());
    }

    public boolean existeNumeroSim(String numero, Integer excludeId) {
        if (excludeId != null) {
            return simRepository.findByNumeroOptimized(numero)
                    .map(sim -> !sim.getId().equals(excludeId))
                    .orElse(false);
        }
        return simRepository.findByNumeroOptimized(numero).isPresent();
    }

    @Transactional
    public void guardarSaldo(Integer simId, BigDecimal saldoActual, BigDecimal datos, Date fecha) {
        Sim sim = simRepository.findById(simId)
                .orElseThrow(() -> new EntityNotFoundException("SIM no encontrada."));
        HistorialSaldosSim historial = new HistorialSaldosSim();
        historial.setSim(sim);
        historial.setSaldoActual(sim.getTarifa().usaSaldo() ? saldoActual : null);
        historial.setDatos(sim.getTarifa().usaDatos() ? datos : null);
        historial.setFecha(fecha != null ? fecha : Date.valueOf(LocalDate.now()));
        historialSaldosSimRepository.save(historial);
    }

    @Transactional(readOnly = true)
    public Sim obtenerSim(Integer id) {
        return simRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("SIM no encontrada con ID: " + id));
    }

    @Transactional(readOnly = true)
    public List<HistorialSaldosSim> obtenerHistorialSaldos(Integer simId) {
        Sim sim = simRepository.findById(simId)
                .orElseThrow(() -> new EntityNotFoundException("SIM no encontrada con ID: " + simId));
        return historialSaldosSimRepository.findBySimNumeroOrderByFechaDesc(sim.getNumero());
    }

    private Integer generarNuevoGrupo() {
        // Nunca genera un grupo reservado (0 = M2M, 98 = Movistar, 99 = Clientes)
        Set<Integer> reservados = TarifaSimEnum.gruposReservados();
        Integer max = simRepository.findMaxGrupoExcluyendo(reservados);
        int siguiente = (max != null && max > 0 ? max : 0) + 1;
        while (reservados.contains(siguiente)) {
            siguiente++;
        }
        return siguiente;
    }

    private void validarEspacioEnGrupo(Integer grupo, Integer simIdExcluida) {
        Long principales = simRepository.countPrincipalesByGrupo(grupo);
        Long noPrincipales = (simIdExcluida != null)
                ? simRepository.countNonPrincipalesByGrupoExcluding(grupo, simIdExcluida)
                : simRepository.countNonPrincipalesByGrupo(grupo);

        if (noPrincipales >= 5) {
            throw new IllegalStateException("El grupo seleccionado ya tiene el máximo de 5 SIMs no principales.");
        }
        if (principales + noPrincipales >= 6) {
            throw new IllegalStateException("El grupo seleccionado ya tiene el máximo de 6 SIMs.");
        }
    }

    private SimDTO convertToDTO(Sim sim) {
        SimDTO dto = new SimDTO();
        dto.setId(sim.getId());
        dto.setNumero(sim.getNumero());
        dto.setTarifa(sim.getTarifa());
        dto.setResponsable(sim.getResponsable());
        dto.setPrincipal(sim.getPrincipal());
        dto.setGrupo(sim.getGrupo());
        dto.setRecarga(sim.getRecarga());
        dto.setVigencia(sim.getVigencia());
        dto.setContrasena(sim.getContrasena());

        if (sim.getEquipo() != null) {
            // Nuevo mapeo usando IMEI
            dto.setEquipoImei(sim.getEquipo().getImei());
            dto.setEquipoNombre(sim.getEquipo().getNombre());
            // Mantener compatibilidad temporal
            dto.setEquipoId(sim.getEquipo().getId());
        }

        return dto;
    }


    private SimDTO convertFromOptimizedQuery(Object[] row) {
        SimDTO dto = new SimDTO();
        dto.setId((Integer) row[0]);
        dto.setNumero((String) row[1]);
        dto.setTarifa(TarifaSimEnum.valueOf((String) row[2]));
        dto.setVigencia((Date) row[3]);
        dto.setRecarga((BigDecimal) row[4]);
        dto.setResponsable(ResponsableSimEnum.valueOf((String) row[5]));
        dto.setPrincipal(PrincipalSimEnum.valueOf((String) row[6]));
        dto.setGrupo((Integer) row[7]);
        dto.setContrasena((String) row[9]);

        if (row[10] != null) {
            dto.setEquipoImei((String) row[10]);
            dto.setEquipoNombre((String) row[11]);
        }

        return dto;
    }

    @Transactional(readOnly = true)
    public SimDTO obtenerSimDTOPorId(Integer id) {
        return simRepository.findById(id)
                .map(this::convertToDTO)
                .orElseThrow(() -> new EntityNotFoundException("SIM no encontrada"));
    }

    @Cacheable(value = "gruposDisponibles", unless = "#result.isEmpty()")
        public List<Integer> obtenerGruposDisponiblesOptimizado() {
            return simRepository.findAllGroupsOptimized().stream()
                    .filter(group -> {
                        if (TarifaSimEnum.gruposReservados().contains(group)) return false;

                        Long principalCount = simRepository.countPrincipalesByGrupoNative(group);
                        Long nonPrincipalCount = simRepository.countNonPrincipalesByGrupoNative(group);

                        return (principalCount == 1 && nonPrincipalCount < 5) ||
                                (principalCount == 0 && nonPrincipalCount == 0);
                    })
                    .toList();
    }

    @Transactional(readOnly = true)
    public HistorialSaldosSim obtenerUltimoSaldo(Integer simId) {
        Sim sim = simRepository.findById(simId)
                .orElseThrow(() -> new EntityNotFoundException("SIM no encontrada con ID: " + simId));

        List<HistorialSaldosSim> historial = historialSaldosSimRepository.findBySimNumeroOrderByFechaDesc(sim.getNumero());

        HistorialSaldosSim ultimoSaldo = historial.stream()
                .findFirst()
                .orElse(null);

        return ultimoSaldo;
    }

    @Transactional(readOnly = true)
    public Map<Integer, String> obtenerUltimosSaldosParaLista(List<Integer> simIds) {
        Map<Integer, String> ultimosSaldos = new HashMap<>();

        for (Integer simId : simIds) {
            try {
                Sim sim = simRepository.findById(simId).orElse(null);
                if (sim == null) continue;

                List<HistorialSaldosSim> historial = historialSaldosSimRepository.findBySimNumeroOrderByFechaDesc(sim.getNumero());

                if (!historial.isEmpty()) {
                    HistorialSaldosSim ultimoRegistro = historial.get(0);
                    if (ultimoRegistro != null) {
                        if (sim.getTarifa().usaSaldo() && ultimoRegistro.getSaldoActual() != null) {
                            ultimosSaldos.put(simId, "$" + ultimoRegistro.getSaldoActual().toString());
                        } else if (sim.getTarifa().usaDatos() && ultimoRegistro.getDatos() != null) {
                            int datosEnteros = ultimoRegistro.getDatos().intValue();
                            ultimosSaldos.put(simId, datosEnteros + " MB");
                        } else {
                            ultimosSaldos.put(simId, "N/A");
                        }
                    }
                     else {
                        ultimosSaldos.put(simId, "N/A");
                    }
                } else {
                    ultimosSaldos.put(simId, "Sin registros");
                }
            } catch (Exception e) {
                ultimosSaldos.put(simId, "Error");
            }
        }

        return ultimosSaldos;
    }

    public BigDecimal obtenerSaldoNumerico(Integer simId) {
        try {
            HistorialSaldosSim ultimo = obtenerUltimoSaldo(simId);
            if (ultimo != null && ultimo.getSaldoActual() != null) {
                return ultimo.getSaldoActual();
            }
            return BigDecimal.ZERO;
        } catch (Exception e) {
            return BigDecimal.ZERO;
        }
    }

    @Transactional
    public void aprobarAlertaSaldo(Integer simId) {
        // Obtenemos el historial más reciente de esa SIM
        HistorialSaldosSim ultimoSaldo = obtenerUltimoSaldo(simId);

        if (ultimoSaldo != null) {
            // Marcamos ESE registro específico como revisado
            ultimoSaldo.setRevisado(true);
            historialSaldosSimRepository.save(ultimoSaldo);
        } else {
            throw new EntityNotFoundException("No hay historial para aprobar.");
        }
    }

    @Transactional
    public void eliminarHistorialSaldo(Integer id) {
        if (!historialSaldosSimRepository.existsById(id)) {
            throw new EntityNotFoundException("Registro de historial no encontrado.");
        }
        historialSaldosSimRepository.deleteById(id);
    }

    @Transactional
    public void actualizarHistorialSaldo(Integer id, BigDecimal saldoActual, BigDecimal datos, Date fecha) {
        HistorialSaldosSim historial = historialSaldosSimRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Registro de historial no encontrado."));

        if (saldoActual != null) historial.setSaldoActual(saldoActual);
        if (datos != null) historial.setDatos(datos);
        if (fecha != null) historial.setFecha(fecha);
        historial.setRevisado(false);

        historialSaldosSimRepository.save(historial);
    }

    @Transactional
    public void actualizarRecargaPorCambioEstatusEquipo(Integer simId, BigDecimal nuevaRecarga) {
        Sim sim = simRepository.findById(simId)
                .orElseThrow(() -> new EntityNotFoundException("SIM no encontrada"));

        BigDecimal recargaAnterior = sim.getRecarga();
        sim.setRecarga(nuevaRecarga);
        simRepository.save(sim);

        List<CuentaPorPagar> cuentasPendientes = cuentaPorPagarRepository.findCuentasPendientesPorSim(simId);

        for (CuentaPorPagar cuenta : cuentasPendientes) {
            BigDecimal montoPagado = cuenta.getMontoPagado() != null ? cuenta.getMontoPagado() : BigDecimal.ZERO;
            BigDecimal nuevoSaldo = nuevaRecarga.subtract(montoPagado);

            cuenta.setMonto(nuevaRecarga);
            cuenta.setSaldoPendiente(nuevoSaldo);

            if (nuevoSaldo.compareTo(BigDecimal.ZERO) <= 0) {
                cuenta.setEstatus("Pagado");
            } else if (montoPagado.compareTo(BigDecimal.ZERO) > 0) {
                cuenta.setEstatus("En proceso");
            }

            cuentaPorPagarRepository.save(cuenta);
        }
    }

    @Transactional
    public void sincronizarCuentaPorPagarPorEquipo(Sim sim) {
        if (sim == null || sim.getId() == null) {
            return;
        }
        if (sim.getResponsable() != ResponsableSimEnum.TSS) {
            return;
        }

        List<CuentaPorPagar> cuentas = cuentaPorPagarRepository.findBySimId(sim.getId());
        if (cuentas.isEmpty()) {
            return;
        }

        String nombreCuentaCorrecto;
        if (sim.getEquipo() != null) {
            nombreCuentaCorrecto = determinarNombreCuenta(sim.getEquipo());
        } else {
            nombreCuentaCorrecto = "BN";
        }

        Set<Integer> transaccionesProcesadas = new HashSet<>();
        for (CuentaPorPagar cuenta : cuentas) {
            Transaccion transaccion = cuenta.getTransaccion();
            if (transaccion == null || transaccion.getId() == null) continue;
            if (!transaccionesProcesadas.add(transaccion.getId())) continue;

            String nombreTx = transaccion.getCuenta() != null ? transaccion.getCuenta().getNombre() : "";
            if (!nombreCuentaCorrecto.equals(nombreTx)) {
                CuentasTransacciones nuevaCuenta = buscarOCrearCuentaConCategoria(
                        nombreCuentaCorrecto, transaccion.getCategoria());
                transaccion.setCuenta(nuevaCuenta);
                transaccionRepository.save(transaccion);
            }
        }

        for (CuentaPorPagar cuenta : cuentas) {
            if ("Pagado".equals(cuenta.getEstatus())) {
                continue;
            }
            String nombreActual = cuenta.getCuenta() != null ? cuenta.getCuenta().getNombre() : "";
            if (!nombreCuentaCorrecto.equals(nombreActual)) {
                CuentasTransacciones nuevaCuenta = buscarOCrearCuentaConCategoria(
                        nombreCuentaCorrecto, cuenta.getTransaccion().getCategoria());
                cuenta.setCuenta(nuevaCuenta);

                String nuevoFolio = nombreCuentaCorrecto + "-"
                        + String.format("%02d", cuenta.getNumeroPago());
                cuenta.setFolio(nuevoFolio);

                cuentaPorPagarRepository.save(cuenta);
            }
        }
    }

    @Transactional
    public CuentasTransacciones resolverCuentaParaSim(Sim sim, CategoriaTransacciones categoria) {
        String nombreCuenta;
        if (sim != null && sim.getEquipo() != null) {
            nombreCuenta = determinarNombreCuenta(sim.getEquipo());
        } else {
            nombreCuenta = "BN";
        }
        return buscarOCrearCuentaConCategoria(nombreCuenta, categoria);
    }

    @Transactional
    public Map<String, Object> repararTodasLasCuentasPorPagarPorEquipo() {
        List<Sim> sims = simRepository.findAll();
        int procesadas = 0;
        int corregidas = 0;

        for (Sim sim : sims) {
            if (sim.getResponsable() != ResponsableSimEnum.TSS) continue;
            List<CuentaPorPagar> cuentas = cuentaPorPagarRepository.findBySimId(sim.getId());
            if (cuentas.isEmpty()) continue;

            procesadas++;
            try {
                sincronizarCuentaPorPagarPorEquipo(sim);
                corregidas++;
            } catch (Exception e) {
                System.err.println("Error reparando SIM " + sim.getNumero() + ": " + e.getMessage());
            }
        }

        Map<String, Object> resultado = new HashMap<>();
        resultado.put("simsProcesadas", procesadas);
        resultado.put("simsCorregidas", corregidas);
        return resultado;
    }

    @Transactional
    public Map<String, Object> repararCuentaPorPagarPorNumeroSim(String numeroSim) {
        Map<String, Object> resultado = new HashMap<>();

        Sim sim = simRepository.findByNumeroOptimized(numeroSim)
                .orElse(null);

        if (sim == null) {
            resultado.put("error", "No se encontró ninguna SIM con el número: " + numeroSim);
            return resultado;
        }

        if (sim.getResponsable() != ResponsableSimEnum.TSS) {
            resultado.put("error", "La SIM " + numeroSim + " no es de TSS, no genera cuentas por pagar");
            return resultado;
        }

        List<CuentaPorPagar> cuentasAntes = cuentaPorPagarRepository.findBySimId(sim.getId());
        resultado.put("numeroSim", numeroSim);
        resultado.put("simId", sim.getId());
        resultado.put("equipoActual", sim.getEquipo() != null ? sim.getEquipo().getNombre() : "SIN EQUIPO");
        resultado.put("cuentaCorrecta", sim.getEquipo() != null ? determinarNombreCuenta(sim.getEquipo()) : "BN");
        resultado.put("cuentasEncontradas", cuentasAntes.size());

        try {
            sincronizarCuentaPorPagarPorEquipo(sim);
            resultado.put("estado", "OK - Cuentas sincronizadas");
        } catch (Exception e) {
            resultado.put("estado", "ERROR: " + e.getMessage());
        }

        return resultado;
    }
}