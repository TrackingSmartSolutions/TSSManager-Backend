package com.tss.tssmanager_backend.service;

import com.tss.tssmanager_backend.dto.ReporteDTO;
import com.tss.tssmanager_backend.entity.Actividad;
import com.tss.tssmanager_backend.entity.Usuario;
import com.tss.tssmanager_backend.enums.EstatusActividadEnum;
import com.tss.tssmanager_backend.repository.ActividadRepository;
import com.tss.tssmanager_backend.repository.NotaTratoRepository;
import com.tss.tssmanager_backend.repository.UsuarioRepository;
import com.tss.tssmanager_backend.security.CustomUserDetails;
import com.tss.tssmanager_backend.utils.DateUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class ReporteService {

    /** Tamaño de lote para el IN (...) — evita pasarse del límite de parámetros del driver. */
    private static final int CHUNK_SIZE = 500;
    private static final String EMPRESA_DESCONOCIDA = "Sin empresa";

    @Autowired
    private ActividadRepository actividadRepository;
    @Autowired
    private NotaTratoRepository notaTratoRepository;
    @Autowired
    private UsuarioRepository usuarioRepository;

    @Transactional(readOnly = true)
    public ReporteDTO generarReporteActividades(LocalDate startDate, LocalDate endDate, String nombreUsuario) {
        Integer userId = resolverUsuarioId(nombreUsuario);

        Instant start = DateUtils.localDateToInstantStartOfDay(startDate);
        Instant end = DateUtils.localDateToInstantEndOfDay(endDate);

        List<Actividad> actividades =
                actividadRepository.findByUsuarioCompletadoIdAndFechaCompletadoBetween(userId, start, end);

        // Una sola consulta para todos los nombres de empresa, en lugar de una por actividad.
        Map<Integer, String> empresaPorTrato = cargarEmpresasPorTrato(actividades);

        ReporteDTO reporte = new ReporteDTO();
        reporte.setActividades(construirActividades(actividades));
        reporte.setEmpresas(construirEmpresas(actividades, empresaPorTrato));
        reporte.setNotas(construirNotas(actividades, empresaPorTrato));
        reporte.setStartDate(startDate.toString());
        reporte.setEndDate(endDate.toString());

        return reporte;
    }

    /* ------------------------------------------------------------------ */
    /* Resolución del usuario del reporte                                  */
    /* ------------------------------------------------------------------ */

    private Integer resolverUsuarioId(String nombreUsuario) {
        CustomUserDetails userDetails =
                (CustomUserDetails) SecurityContextHolder.getContext().getAuthentication().getPrincipal();

        boolean puedeVerOtros = userDetails.getAuthorities().stream()
                .anyMatch(auth -> "ROLE_ADMINISTRADOR".equals(auth.getAuthority())
                        || "ROLE_GESTOR".equals(auth.getAuthority()));

        if (nombreUsuario == null || nombreUsuario.isBlank() || !puedeVerOtros) {
            return userDetails.getId();
        }

        String buscado = nombreUsuario.trim();
        Usuario usuario = usuarioRepository.findByNombre(buscado);

        if (usuario == null) {
            // Fallback tolerante a mayúsculas/espacios.
            usuario = usuarioRepository.findAll().stream()
                    .filter(u -> u.getNombre() != null && u.getNombre().trim().equalsIgnoreCase(buscado))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Usuario no encontrado: " + buscado));
        }

        return usuario.getId();
    }

    /* ------------------------------------------------------------------ */
    /* Carga por lotes de tratoId -> nombre de empresa                     */
    /* ------------------------------------------------------------------ */

    private Map<Integer, String> cargarEmpresasPorTrato(List<Actividad> actividades) {
        Set<Integer> tratoIds = actividades.stream()
                .map(Actividad::getTratoId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        if (tratoIds.isEmpty()) {
            return Collections.emptyMap();
        }

        List<Integer> ids = new ArrayList<>(tratoIds);
        Map<Integer, String> resultado = new HashMap<>(ids.size());

        for (int i = 0; i < ids.size(); i += CHUNK_SIZE) {
            List<Integer> lote = ids.subList(i, Math.min(i + CHUNK_SIZE, ids.size()));

            for (Object[] fila : actividadRepository.findEmpresaNamesByTratoIds(lote)) {
                if (fila[0] == null) {
                    continue;
                }
                Integer tratoId = ((Number) fila[0]).intValue();
                String nombre = fila[1] != null ? fila[1].toString().trim() : EMPRESA_DESCONOCIDA;
                resultado.put(tratoId, nombre.isEmpty() ? EMPRESA_DESCONOCIDA : nombre);
            }
        }

        return resultado;
    }

    private String nombreEmpresa(Actividad actividad, Map<Integer, String> empresaPorTrato) {
        if (actividad.getTratoId() == null) {
            return EMPRESA_DESCONOCIDA;
        }
        return empresaPorTrato.getOrDefault(actividad.getTratoId(), EMPRESA_DESCONOCIDA);
    }

    /* ------------------------------------------------------------------ */
    /* Construcción de cada bloque del reporte                             */
    /* ------------------------------------------------------------------ */

    private List<ReporteDTO.ActividadCount> construirActividades(List<Actividad> actividades) {
        Map<String, Map<String, Long>> porTipoYMedio = actividades.stream()
                .collect(Collectors.groupingBy(
                        a -> a.getTipo().name(),
                        Collectors.groupingBy(this::getMedio, Collectors.counting())
                ));

        return porTipoYMedio.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .flatMap(tipoEntry -> tipoEntry.getValue().entrySet().stream()
                        .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                        .map(medioEntry -> new ReporteDTO.ActividadCount(
                                medioEntry.getKey(),
                                medioEntry.getValue().intValue(),
                                getColor(tipoEntry.getKey()),
                                tipoEntry.getKey()
                        )))
                .collect(Collectors.toList());
    }

    private List<ReporteDTO.EmpresaCount> construirEmpresas(
            List<Actividad> actividades, Map<Integer, String> empresaPorTrato) {

        Map<String, Long> conteo = actividades.stream()
                .collect(Collectors.groupingBy(a -> nombreEmpresa(a, empresaPorTrato), Collectors.counting()));

        // Orden descendente por interacciones; el front ya no depende del orden del HashMap.
        return conteo.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .map(e -> new ReporteDTO.EmpresaCount(e.getKey(), e.getValue().intValue()))
                .collect(Collectors.toList());
    }

    private List<ReporteDTO.Nota> construirNotas(
            List<Actividad> actividades, Map<Integer, String> empresaPorTrato) {

        return actividades.stream()
                .filter(a -> a.getEstatus() == EstatusActividadEnum.CERRADA)
                .map(a -> new ReporteDTO.Nota(
                        nombreEmpresa(a, empresaPorTrato),
                        a.getNotas() != null ? a.getNotas() : "Sin notas",
                        a.getRespuesta() != null ? a.getRespuesta().name() : "No",
                        a.getInteres() != null ? a.getInteres().name() : "Bajo"
                ))
                .collect(Collectors.toList());
    }

    /* ------------------------------------------------------------------ */
    /* Helpers de presentación                                             */
    /* ------------------------------------------------------------------ */

    private String getColor(String type) {
        switch (type) {
            case "REUNIONES": return "#ff6b6b";
            case "LLAMADAS":  return "#4ecdc4";
            case "CORREOS":   return "#45b7d1";
            case "MENSAJES":  return "#96ceb4";
            default:          return "#45b7d1";
        }
    }

    private String getMedio(Actividad actividad) {
        String tipo = actividad.getTipo().name();
        String medio = actividad.getMedio() != null ? actividad.getMedio().name() : "SIN_MEDIO";

        switch (tipo) {
            case "TAREAS":
                switch (medio) {
                    case "ACTIVIDAD": return "Actividad";
                    case "CORREO":    return "Correo";
                    case "MENSAJE":   return "Mensaje";
                    default:          return "Otros";
                }
            case "LLAMADAS":
                switch (medio) {
                    case "TELEFONO": return "Teléfono";
                    case "WHATSAPP": return "WhatsApp";
                    default:         return "Otros";
                }
            case "REUNIONES":
                switch (medio) {
                    case "VIRTUAL":    return "Virtual";
                    case "PRESENCIAL": return "Presencial";
                    default:           return "Otros";
                }
            default:
                return medio;
        }
    }
}