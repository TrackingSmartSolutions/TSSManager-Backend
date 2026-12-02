package com.tss.tssmanager_backend.service;

import com.tss.tssmanager_backend.entity.CategoriaTransacciones;
import com.tss.tssmanager_backend.entity.CuentaPorPagar;
import com.tss.tssmanager_backend.entity.CuentasTransacciones;
import com.tss.tssmanager_backend.entity.Transaccion;
import com.tss.tssmanager_backend.enums.EsquemaTransaccionEnum;
import com.tss.tssmanager_backend.enums.TipoTransaccionEnum;
import com.tss.tssmanager_backend.repository.CategoriaTransaccionesRepository;
import com.tss.tssmanager_backend.repository.CuentaPorPagarRepository;
import com.tss.tssmanager_backend.repository.CuentasTransaccionesRepository;
import com.tss.tssmanager_backend.repository.TransaccionRepository;
import org.springframework.context.annotation.Lazy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class TransaccionService {

    private static final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(TransaccionService.class);

    @Autowired
    private TransaccionRepository transaccionRepository;
    @Autowired
    private CategoriaTransaccionesRepository categoriaRepository;
    @Autowired
    private CuentasTransaccionesRepository cuentaRepository;
    @Autowired
    private CuentaPorPagarRepository cuentaPorPagarRepository;
    @Autowired
    private com.tss.tssmanager_backend.repository.CuentaPorCobrarRepository cuentaPorCobrarRepository;
    @Autowired
    @Lazy
    private CuentaPorPagarService cuentaPorPagarService;
    @Autowired
    @Lazy
    private CuentaPorCobrarService cuentaPorCobrarService;

    public List<Transaccion> obtenerTodas() {
        List<Transaccion> transacciones = transaccionRepository.findAll();

        // Una sola consulta extra para todos los ingresos
        Set<Integer> cxcConComprobante = new HashSet<>(cuentaPorCobrarRepository.findIdsConComprobante());
        for (Transaccion t : transacciones) {
            marcarComprobante(t, cxcConComprobante);
        }
        return transacciones;
    }

    static void marcarComprobante(Transaccion t, Set<Integer> cxcConComprobante) {
        String origen = null;
        if (t.getTipo() == TipoTransaccionEnum.INGRESO
                && t.getCuentaPorCobrarId() != null
                && cxcConComprobante.contains(t.getCuentaPorCobrarId())) {
            origen = "CXC";
        } else if (t.getTipo() == TipoTransaccionEnum.GASTO
                && t.getCuentaPorPagarId() != null
                && ComprobantePagoService.esDescargable(t.getComprobantePagoUrl())) {
            origen = "CXP";
        }
        t.setTieneComprobante(origen != null);
        t.setOrigenComprobante(origen);
    }

    /** URL del comprobante de un pago de CxP, o null si la transacción no tiene uno descargable. */
    public String obtenerUrlComprobanteCxP(Integer transaccionId) {
        return transaccionRepository.findById(transaccionId)
                .filter(t -> t.getTipo() == TipoTransaccionEnum.GASTO && t.getCuentaPorPagarId() != null)
                .map(Transaccion::getComprobantePagoUrl)
                .filter(ComprobantePagoService::esDescargable)
                .orElse(null);
    }

    @Transactional
    public void eliminarTransaccion(Integer id) {
        Transaccion transaccion = transaccionRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("La transacción no existe."));

        if (transaccion.getCuentaPorPagarId() != null) {
            cuentaPorPagarService.revertirPagoDesdeTransaccion(transaccion);
        }
        if (transaccion.getCuentaPorCobrarId() != null) {
            cuentaPorCobrarService.revertirPagoDesdeTransaccion(transaccion);
        }
        transaccionRepository.deleteById(id);
    }

    @Transactional
    public Transaccion agregarTransaccion(Transaccion transaccion) {
        if (transaccion.getFecha() == null || transaccion.getTipo() == null || transaccion.getCategoria() == null ||
                transaccion.getMonto() == null || transaccion.getMonto().compareTo(BigDecimal.ZERO) <= 0 ||
                transaccion.getFechaPago() == null || transaccion.getFormaPago() == null) {
            throw new IllegalArgumentException("Todos los campos obligatorios deben estar completos y el monto debe ser mayor a 0.");
        }

        if (transaccion.getCuenta() == null && transaccion.getNombreCuenta() != null && transaccion.getCategoria() != null) {
            CuentasTransacciones cuenta = crearCuentaSiNoExiste(transaccion.getNombreCuenta(), transaccion.getCategoria().getId());
            transaccion.setCuenta(cuenta);
        }

        if (transaccion.getCuenta() == null) {
            throw new IllegalArgumentException("La cuenta es obligatoria.");
        }

        int totalPagos = transaccion.getNumeroPagos() != null ? transaccion.getNumeroPagos() : getDefaultPagos(transaccion.getEsquema());

        if ("INGRESO".equals(transaccion.getTipo().name()) && totalPagos > 1) {
            Transaccion primeraTransaccionGuardada = null;
            LocalDate fechaInicial = transaccion.getFechaPago();
            String notaOriginal = transaccion.getNotas() != null ? transaccion.getNotas() : "";

            for (int i = 0; i < totalPagos; i++) {
                Transaccion t = new Transaccion();

                t.setFecha(transaccion.getFecha());
                t.setTipo(transaccion.getTipo());
                t.setCategoria(transaccion.getCategoria());
                t.setCuenta(transaccion.getCuenta());
                t.setMonto(transaccion.getMonto());
                t.setEsquema(transaccion.getEsquema());
                t.setNumeroPagos(totalPagos);
                t.setFormaPago(transaccion.getFormaPago());

                LocalDate nuevaFechaPago = calcularFechaPago(fechaInicial, transaccion.getEsquema(), i);
                t.setFechaPago(nuevaFechaPago);

                t.setNotas(notaOriginal + " (Pago " + (i + 1) + " de " + totalPagos + ")");

                t.setFechaCreacion(LocalDateTime.now());
                t.setFechaModificacion(LocalDateTime.now());

                Transaccion saved = transaccionRepository.save(t);

                if (i == 0) {
                    primeraTransaccionGuardada = saved;
                }
            }
            return primeraTransaccionGuardada;
        }

        else {
            transaccion.setFechaCreacion(LocalDateTime.now());
            transaccion.setFechaModificacion(LocalDateTime.now());
            Transaccion savedTransaccion = transaccionRepository.save(transaccion);

            if ("GASTO".equals(transaccion.getTipo().name())) {
                generarCuentasPorPagar(savedTransaccion);
            }

            return savedTransaccion;
        }
    }

    private CuentasTransacciones crearCuentaSiNoExiste(String nombreCuenta, Integer categoriaId) {
        // Buscar la categoría por ID
        CategoriaTransacciones categoria = categoriaRepository.findById(categoriaId)
                .orElseThrow(() -> new IllegalArgumentException("La categoría con ID " + categoriaId + " no existe."));

        // Verificar si la cuenta ya existe con ese nombre Y esa categoría específica
        List<CuentasTransacciones> cuentasExistentes = cuentaRepository.findByNombreAndCategoria(nombreCuenta, categoria);
        if (cuentasExistentes != null && !cuentasExistentes.isEmpty()) {
            return cuentasExistentes.get(0); // Retornar la primera si hay duplicados
        }

        // Crear nueva cuenta
        CuentasTransacciones nuevaCuenta = new CuentasTransacciones();
        nuevaCuenta.setNombre(nombreCuenta);
        nuevaCuenta.setCategoria(categoria);
        return cuentaRepository.save(nuevaCuenta);
    }

    private void generarCuentasPorPagar(Transaccion transaccion) {
        List<CuentaPorPagar> cuentasPorPagar = new ArrayList<>();
        LocalDate fechaPagoInicial = transaccion.getFechaPago();
        EsquemaTransaccionEnum esquema = transaccion.getEsquema();
        BigDecimal monto = transaccion.getMonto();
        String formaPago = transaccion.getFormaPago();
        String nota = transaccion.getNotas();

        // Usar el número de pagos personalizado o el por defecto
        int totalPagos = transaccion.getNumeroPagos() != null ? transaccion.getNumeroPagos() : getDefaultPagos(esquema);

        for (int i = 0; i < totalPagos; i++) {
            CuentaPorPagar cuentaPorPagar = new CuentaPorPagar();
            cuentaPorPagar.setTransaccion(transaccion);
            cuentaPorPagar.setCuenta(transaccion.getCuenta());

            // Calcular fecha de pago según el esquema
            LocalDate fechaPago = calcularFechaPago(fechaPagoInicial, esquema, i);

            cuentaPorPagar.setFechaPago(fechaPago);
            cuentaPorPagar.setMonto(monto);
            cuentaPorPagar.setMontoPagado(BigDecimal.ZERO);
            cuentaPorPagar.setSaldoPendiente(monto);
            cuentaPorPagar.setFormaPago(formaPago);
            cuentaPorPagar.setEstatus("Pendiente");
            cuentaPorPagar.setNota(nota);
            cuentaPorPagar.setFolio(transaccion.getCuenta().getNombre() + "-" + String.format("%02d", i + 1));
            cuentaPorPagar.setNumeroPago(i + 1);
            cuentaPorPagar.setTotalPagos(totalPagos);
            cuentaPorPagar.setFechaCreacion(LocalDateTime.now());
            cuentasPorPagar.add(cuentaPorPagar);
        }

        cuentaPorPagarRepository.saveAll(cuentasPorPagar);
    }

    private int getDefaultPagos(EsquemaTransaccionEnum esquema) {
        switch (esquema) {
            case UNICA: return 1;
            case SEMANAL: return 4;
            case QUINCENAL: return 6;
            case MENSUAL: return 12;
            case BIMESTRAL: return 6;
            case TRIMESTRAL: return 4;
            case SEMESTRAL: return 4;
            case ANUAL: return 3;
            default: return 1;
        }
    }

    private LocalDate calcularFechaPago(LocalDate fechaInicial, EsquemaTransaccionEnum esquema, int incremento) {
        switch (esquema) {
            case UNICA:
                return fechaInicial;
            case SEMANAL:
                return fechaInicial.plusWeeks(incremento);
            case QUINCENAL:
                return fechaInicial.plusDays(incremento * 14);
            case MENSUAL:
                return fechaInicial.plusMonths(incremento);
            case BIMESTRAL:
                return fechaInicial.plusMonths(incremento * 2);
            case TRIMESTRAL:
                return fechaInicial.plusMonths(incremento * 3);
            case SEMESTRAL:
                return fechaInicial.plusMonths(incremento * 6);
            case ANUAL:
                return fechaInicial.plusYears(incremento);
            default:
                return fechaInicial;
        }
    }

    @Transactional
    public CategoriaTransacciones agregarCategoria(CategoriaTransacciones categoria) {
        if (categoria.getTipo() == null || categoria.getDescripcion() == null || categoria.getDescripcion().trim().isEmpty()) {
            throw new IllegalArgumentException("El tipo y la descripción son obligatorios.");
        }
        return categoriaRepository.save(categoria);
    }

    @Transactional
    public void eliminarCategoria(Integer id) {
        if (!categoriaRepository.existsById(id)) {
            throw new IllegalArgumentException("La categoría con ID " + id + " no existe.");
        }
        categoriaRepository.deleteById(id);
    }

    public List<CategoriaTransacciones> obtenerTodasLasCategorias() {
        return categoriaRepository.findAll();
    }

    @Transactional
    public CuentasTransacciones agregarCuenta(CuentasTransacciones cuenta) {
        if (cuenta.getNombre() == null || cuenta.getNombre().trim().isEmpty() || cuenta.getCategoria() == null) {
            throw new IllegalArgumentException("El nombre y la categoría son obligatorios.");
        }
        return cuentaRepository.save(cuenta);
    }

    @Transactional
    public void eliminarCuenta(Integer id) {
        if (!cuentaRepository.existsById(id)) {
            throw new IllegalArgumentException("La cuenta con ID " + id + " no existe.");
        }
        cuentaRepository.deleteById(id);
    }

    public List<CuentasTransacciones> obtenerTodasLasCuentas() {
        return cuentaRepository.findAll();
    }
}