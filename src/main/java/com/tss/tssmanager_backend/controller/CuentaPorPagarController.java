package com.tss.tssmanager_backend.controller;

import com.tss.tssmanager_backend.dto.CuentaPorPagarDTO;
import com.tss.tssmanager_backend.dto.PagoMasivoEstadoDTO;
import com.tss.tssmanager_backend.dto.PagoMasivoRequestDTO;
import com.tss.tssmanager_backend.dto.PagoMasivoResumenDTO;
import com.tss.tssmanager_backend.dto.RegenerarRequestDTO;
import com.tss.tssmanager_backend.dto.ReporteCuentasPorPagarDTO;
import com.tss.tssmanager_backend.entity.CuentaPorPagar;
import com.tss.tssmanager_backend.service.ComprobantePagoService;
import com.tss.tssmanager_backend.service.CuentaPorPagarService;
import com.tss.tssmanager_backend.service.PagoMasivoCxPService;
import com.tss.tssmanager_backend.security.CustomUserDetails;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import com.tss.tssmanager_backend.service.ReporteCuentasPorPagarService;
import com.tss.tssmanager_backend.service.TransaccionService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/cuentas-por-pagar")
public class CuentaPorPagarController {

    @Autowired
    private CuentaPorPagarService cuentasPorPagarService;
    @Autowired
    private ReporteCuentasPorPagarService reporteService;
    @Autowired
    private com.tss.tssmanager_backend.service.CalendarioService calendarioService;
    @Autowired
    private PagoMasivoCxPService pagoMasivoCxPService;
    @Autowired
    private ComprobantePagoService comprobantePagoService;

    private static final Logger logger = LoggerFactory.getLogger(CuentaPorPagarController.class);

    @GetMapping
    public ResponseEntity<List<CuentaPorPagar>> obtenerTodasLasCuentasPorPagar(
            @RequestParam(required = false) String estatus) {
        try {
            List<CuentaPorPagar> cuentas = cuentasPorPagarService.obtenerTodas(estatus);
            return new ResponseEntity<>(cuentas, HttpStatus.OK);
        } catch (Exception e) {
            return new ResponseEntity<>(null, HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    @PostMapping("/marcar-como-pagada")
    public ResponseEntity<Void> marcarComoPagada(@RequestBody CuentaPorPagarDTO request) {
        try {
            cuentasPorPagarService.marcarComoPagada(
                    request.getId(),
                    request.getFechaPago(),
                    request.getMontoPago(),
                    request.getFormaPago(),
                    request.getUsuarioId(),
                    false,
                    request.getCantidadCreditos()
            );
            calendarioService.invalidarCacheCalendario();
            return new ResponseEntity<>(HttpStatus.NO_CONTENT);
        } catch (IllegalArgumentException e) {
            return new ResponseEntity<>(HttpStatus.BAD_REQUEST);
        } catch (Exception e) {
            return new ResponseEntity<>(HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    /**
     * Igual que marcar-como-pagada, con comprobante. El archivo se sube antes de abrir la transacción del pago:
     * si la subida falla no se registra el pago, y si el pago falla se borra el archivo subido.
     */
    @PostMapping(value = "/{id}/marcar-como-pagada-con-comprobante", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> marcarComoPagadaConComprobante(
            @PathVariable Integer id,
            @RequestParam("montoPago") BigDecimal montoPago,
            @RequestParam("formaPago") String formaPago,
            @RequestParam(value = "usuarioId", required = false) Integer usuarioId,
            @RequestParam(value = "cantidadCreditos", required = false) Integer cantidadCreditos,
            @RequestPart("comprobante") MultipartFile comprobante) {
        try {
            comprobantePagoService.validarPdf(comprobante);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("mensaje", e.getMessage()));
        }

        ComprobantePagoService.ArchivoSubido archivo;
        try {
            archivo = comprobantePagoService.subir(comprobante);
        } catch (Exception e) {
            logger.error("Error al subir el comprobante de la CxP {}; no se registró el pago", id, e);
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .body(Map.of("mensaje", "No se pudo subir el comprobante. El pago no se registró; intente de nuevo."));
        }

        try {
            cuentasPorPagarService.marcarComoPagada(id, null, montoPago, formaPago, usuarioId, false,
                    cantidadCreditos, null, archivo.url());
        } catch (IllegalArgumentException e) {
            comprobantePagoService.eliminar(archivo);
            return ResponseEntity.badRequest().body(Map.of("mensaje", e.getMessage()));
        } catch (Exception e) {
            logger.error("Error al registrar el pago con comprobante de la CxP {}", id, e);
            comprobantePagoService.eliminar(archivo);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("mensaje", "No se pudo registrar el pago."));
        }

        calendarioService.invalidarCacheCalendario();
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}/download-comprobante")
    public ResponseEntity<byte[]> descargarComprobante(@PathVariable Integer id) {
        return comprobantePagoService.respuestaDescarga(cuentasPorPagarService.obtenerUrlUltimoComprobante(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<CuentaPorPagar> actualizarCuentaPorPagar(
            @PathVariable Integer id,
            @RequestBody CuentaPorPagarDTO request) {
        try {
            CuentaPorPagar cuentaActualizada = cuentasPorPagarService.actualizarCuentaPorPagar(
                    id,
                    request.getFechaPago(),
                    request.getMonto(),
                    request.getFormaPago(),
                    request.getNota()
            );
            return ResponseEntity.ok(cuentaActualizada);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        } catch (IllegalStateException e) {
            return ResponseEntity.badRequest().build();
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Object> eliminarCuentaPorPagar(@PathVariable Integer id, @RequestParam Integer usuarioId) {
        try {
            cuentasPorPagarService.eliminarCuentaPorPagar(id, usuarioId);
            return new ResponseEntity<>(HttpStatus.NO_CONTENT);
        } catch (IllegalArgumentException e) {
            return new ResponseEntity<>(HttpStatus.NOT_FOUND);
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
        } catch (Exception e) {
            return new ResponseEntity<>(HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    @PostMapping("/regenerar")
    public ResponseEntity<Void> regenerarCuentasPorPagar(@RequestBody RegenerarRequestDTO request) {
        try {
            if (request.getNuevoMonto() != null) {
                cuentasPorPagarService.regenerarCuentasPorPagarManual(
                        request.getTransaccionId(),
                        request.getFechaUltimoPago(),
                        request.getNuevoMonto(),
                        request.getFormaPago()
                );
            } else {
                cuentasPorPagarService.regenerarCuentasPorPagarManual(
                        request.getTransaccionId(),
                        request.getFechaUltimoPago(),
                        request.getFormaPago()
                );
            }
            calendarioService.invalidarCacheCalendario();
            return ResponseEntity.ok().build();
        } catch (Exception e) {
            System.err.println("Error al regenerar cuentas por pagar: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    @PostMapping("/marcar-como-pagada-calendario")
    public ResponseEntity<Void> marcarComoPagadaDesdeCalendario(@RequestBody CuentaPorPagarDTO dto) {
        try {
            if (dto.getId() == null || dto.getMontoPago() == null || dto.getFormaPago() == null) {
                return ResponseEntity.badRequest().build();
            }

            cuentasPorPagarService.marcarComoPagada(
                    dto.getId(),
                    LocalDate.now(),
                    dto.getMontoPago(),
                    dto.getFormaPago(),
                    dto.getUsuarioId() != null ? dto.getUsuarioId() : 1,
                    true,
                    dto.getCantidadCreditos()
            );
            calendarioService.invalidarCacheCalendario();
            return ResponseEntity.noContent().build();
        } catch (IllegalArgumentException e) {
            System.err.println("Error de validación: " + e.getMessage());
            return ResponseEntity.badRequest().build();
        } catch (Exception e) {
            System.err.println("Error interno: " + e.getMessage());
            e.printStackTrace();
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    @GetMapping("/reporte/datos")
    public ResponseEntity<ReporteCuentasPorPagarDTO> obtenerDatosReporte(
            @RequestParam String fechaInicio,
            @RequestParam String fechaFin,
            @RequestParam(defaultValue = "Todas") String filtroEstatus,
            @RequestParam(required = false) String filtroCuenta) {
        try {
            LocalDate inicio = LocalDate.parse(fechaInicio);
            LocalDate fin = LocalDate.parse(fechaFin);

            ReporteCuentasPorPagarDTO datos = reporteService.generarDatosReporte(inicio, fin, filtroEstatus, filtroCuenta);
            return ResponseEntity.ok(datos);
        } catch (Exception e) {
            System.err.println("Error al generar datos del reporte: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    @GetMapping("/reporte/pdf")
    public ResponseEntity<byte[]> generarReportePDF(
            @RequestParam String fechaInicio,
            @RequestParam String fechaFin,
            @RequestParam(defaultValue = "Todas") String filtroEstatus,
            @RequestParam(required = false) String filtroCuenta) {
        try {
            LocalDate inicio = LocalDate.parse(fechaInicio);
            LocalDate fin = LocalDate.parse(fechaFin);

            ReporteCuentasPorPagarDTO datos = reporteService.generarDatosReporte(inicio, fin, filtroEstatus, filtroCuenta);
            byte[] pdfBytes = reporteService.generarReportePDF(datos, filtroCuenta);

            DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd");
            String fileName = String.format("reporte_cuentas_por_pagar_%s_%s.pdf",
                    inicio.format(formatter), fin.format(formatter));

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_PDF);
            headers.setContentDispositionFormData("attachment", fileName);
            headers.setContentLength(pdfBytes.length);

            return new ResponseEntity<>(pdfBytes, headers, HttpStatus.OK);
        } catch (Exception e) {
            System.err.println("Error al generar reporte PDF: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    @GetMapping("/reporte/pdf-resumido")
    public ResponseEntity<byte[]> generarReporteResumidoPDF(
            @RequestParam String fechaInicio,
            @RequestParam String fechaFin,
            @RequestParam(defaultValue = "Todas") String filtroEstatus,
            @RequestParam(required = false) String filtroCuenta) { // <--- Agregar parámetro
        try {
            LocalDate inicio = LocalDate.parse(fechaInicio);
            LocalDate fin = LocalDate.parse(fechaFin);

            byte[] pdfBytes = reporteService.generarReporteResumidoPDF(inicio, fin, filtroEstatus, filtroCuenta);

            DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd");
            String fileName = String.format("reporte_resumido_cuentas_por_pagar_%s_%s.pdf",
                    inicio.format(formatter), fin.format(formatter));

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_PDF);
            headers.setContentDispositionFormData("attachment", fileName);
            headers.setContentLength(pdfBytes.length);

            return new ResponseEntity<>(pdfBytes, headers, HttpStatus.OK);
        } catch (Exception e) {
            System.err.println("Error al generar reporte resumido PDF: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    @GetMapping("/{id}")
    public ResponseEntity<CuentaPorPagar> obtenerCuentaPorId(@PathVariable Integer id) {
        try {
            CuentaPorPagar cuenta = cuentasPorPagarService.obtenerPorId(id);
            return ResponseEntity.ok(cuenta);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    @PreAuthorize("hasRole('ADMINISTRADOR')")
    @GetMapping("/pago-masivo/resumen")
    public ResponseEntity<?> resumenPagoMasivo(@RequestParam String categoria) {
        try {
            PagoMasivoResumenDTO resumen = pagoMasivoCxPService.resumen(categoria);
            return ResponseEntity.ok(resumen);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("mensaje", e.getMessage()));
        } catch (Exception e) {
            logger.error("Error al obtener el resumen del pago masivo {}", categoria, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("mensaje", "Error al obtener el resumen del pago masivo"));
        }
    }

    @PreAuthorize("hasRole('ADMINISTRADOR')")
    @PostMapping("/pago-masivo")
    public ResponseEntity<?> iniciarPagoMasivo(@RequestBody PagoMasivoRequestDTO request) {
        try {
            PagoMasivoEstadoDTO estado = pagoMasivoCxPService.iniciar(request, usuarioAutenticadoId());
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(estado);
        } catch (PagoMasivoCxPService.ConflictoPagoMasivoException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("mensaje", e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("mensaje", e.getMessage()));
        } catch (Exception e) {
            logger.error("Error al iniciar el pago masivo {}", request.getCategoria(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("mensaje", "Error al iniciar el pago masivo"));
        }
    }

    @PreAuthorize("hasRole('ADMINISTRADOR')")
    @GetMapping("/pago-masivo/estado")
    public ResponseEntity<?> estadoPagoMasivo(@RequestParam String categoria) {
        try {
            return ResponseEntity.ok(pagoMasivoCxPService.estado(categoria));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("mensaje", e.getMessage()));
        }
    }

    private Integer usuarioAutenticadoId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof CustomUserDetails usuario) {
            return usuario.getId();
        }
        return null;
    }
}