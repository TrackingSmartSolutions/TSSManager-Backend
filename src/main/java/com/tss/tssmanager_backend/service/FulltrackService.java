package com.tss.tssmanager_backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * TSS-005: estatus de los equipos de la plataforma Fulltrack (Track Solution).
 *
 * <ul>
 *   <li>POST /auth/login y /auth/refresh-token; el access_token (JWT, ~60 min) se guarda en memoria.</li>
 *   <li>GET /trackers/all y GET /events/all (último evento por vehículo): 2 llamadas para toda la flota.</li>
 *   <li>"ras_ras_data_ult_comunicacao" viene en UTC con formato dd/MM/yyyy HH:mm:ss (verificado con
 *       llamada real). Más de 25 minutos sin comunicar = no reportando.</li>
 *   <li>Trackers sin evento o con fecha ilegible: "Sin respuesta".</li>
 * </ul>
 * No escribe credenciales ni tokens en el log.
 */
@Service
public class FulltrackService {

    private static final Logger logger = LoggerFactory.getLogger(FulltrackService.class);

    public static final int UMBRAL_MINUTOS = 25;
    public static final String MOTIVO_REPORTANDO = "Reportando";
    public static final String MOTIVO_SIN_RESPUESTA = "Sin respuesta";

    private static final ZoneId ZONA_MX = ZoneId.of("America/Mexico_City");
    /** Estricto: una fecha inexistente (p. ej. 31/02) se trata como ilegible, no se ajusta. */
    private static final DateTimeFormatter FORMATO_API = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm:ss")
            .withResolverStyle(java.time.format.ResolverStyle.STRICT);
    private static final DateTimeFormatter FORMATO_MX = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    /** El token se renueva cuando le quedan menos de 2 minutos. */
    private static final Duration MARGEN_TOKEN = Duration.ofMinutes(2);
    /** Vigencia supuesta si el JWT no trae "exp". */
    private static final Duration VIGENCIA_POR_DEFECTO = Duration.ofMinutes(55);

    @Value("${fulltrack.api.url:https://web-service2.ftdata.com.br}")
    private String apiUrl;

    @Value("${fulltrack.api.username:}")
    private String username;

    @Value("${fulltrack.api.password:}")
    private String password;

    private final RestTemplate restTemplate = crearRestTemplate();
    private final ObjectMapper mapper = new ObjectMapper();

    private String accessToken;
    private String refreshToken;
    private Instant expiraToken;

    private static RestTemplate crearRestTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(15000);
        return new RestTemplate(factory);
    }

    public boolean estaConfigurado() {
        return username != null && !username.isBlank() && password != null && !password.isBlank();
    }

    /**
     * Estatus de los trackers de la cuenta, con la misma forma de mapa que Tracksolid y WhatsGPS:
     * imei, reportando, motivoDetallado, ultimaConexion, ultimoFix, desfaseMinutos.
     * Excluye los IMEI expirados. Lanza excepción si Fulltrack no responde.
     */
    public List<Map<String, Object>> obtenerEstatusEquipos(Set<String> imeisExpirados) {
        if (!estaConfigurado()) {
            logger.warn("Fulltrack: FULLTRACK_USER/FULLTRACK_PASS no configuradas; se omite la consulta");
            return List.of();
        }

        JsonNode trackers = getData("/trackers/all");
        JsonNode eventos = getData("/events/all");

        Map<String, JsonNode> eventoPorImei = new HashMap<>();
        for (JsonNode e : eventos) {
            String imei = texto(e, "ras_ras_id_aparelho");
            if (imei != null) eventoPorImei.put(imei, e);
        }

        Instant ahora = Instant.now();
        List<Map<String, Object>> resultado = new ArrayList<>();
        for (JsonNode t : trackers) {
            String imei = texto(t, "ras_ras_id_aparelho");
            if (imei == null || (imeisExpirados != null && imeisExpirados.contains(imei))) continue;
            JsonNode evento = eventoPorImei.get(imei);
            resultado.add(evaluar(imei,
                    evento != null ? texto(evento, "ras_ras_data_ult_comunicacao") : null,
                    evento != null ? texto(evento, "ras_eve_data_gps") : null,
                    evento != null,
                    ahora));
        }

        logger.info("Fulltrack: {} trackers, {} eventos, {} estatus evaluados",
                trackers.size(), eventos.size(), resultado.size());
        return resultado;
    }

    // ===================== Reglas (estáticas para poder probarlas sin red) =====================

    /** Evalúa un tracker. {@code tieneEvento=false} o fecha ilegible → "Sin respuesta". */
    static Map<String, Object> evaluar(String imei, String ultimaComunicacion, String ultimoGps,
                                       boolean tieneEvento, Instant ahora) {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("imei", imei);
        info.put("retrasado", false);

        Instant comunicacion = tieneEvento ? parsearFechaUtc(ultimaComunicacion) : null;
        Instant gps = parsearFechaUtc(ultimoGps);
        info.put("ultimoFix", gps != null ? formatoMexico(gps) : "N/A");

        if (comunicacion == null) {
            info.put("reportando", false);
            info.put("motivoDetallado", MOTIVO_SIN_RESPUESTA);
            info.put("ultimaConexion", "N/A");
            info.put("desfaseMinutos", "N/A");
            return info;
        }

        long minutos = Math.max(0, Duration.between(comunicacion, ahora).toMinutes());
        boolean reportando = Duration.between(comunicacion, ahora).compareTo(Duration.ofMinutes(UMBRAL_MINUTOS)) <= 0;
        info.put("reportando", reportando);
        info.put("ultimaConexion", formatoMexico(comunicacion));
        info.put("desfaseMinutos", minutos);
        info.put("motivoDetallado", reportando
                ? MOTIVO_REPORTANDO
                : "Sin comunicación hace " + formatoDuracion(minutos) + " (última: " + formatoMexico(comunicacion) + ")");
        return info;
    }

    /** "30/11/2026 20:13:30" en UTC → Instant; null si viene vacía o no tiene el formato esperado. */
    static Instant parsearFechaUtc(String valor) {
        if (valor == null || valor.isBlank()) return null;
        try {
            return LocalDateTime.parse(valor.trim(), FORMATO_API).toInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    static String formatoMexico(Instant instante) {
        return FORMATO_MX.format(instante.atZone(ZONA_MX));
    }

    static String formatoDuracion(long minutos) {
        long dias = minutos / (60 * 24);
        long horas = (minutos / 60) % 24;
        long mins = minutos % 60;
        if (dias > 0) return dias + " d " + horas + " h";
        if (horas > 0) return horas + " h " + mins + " min";
        return mins + " min";
    }

    /** Lee el "exp" de un JWT; null si no se puede. */
    static Instant expiracionJwt(String jwt) {
        try {
            String[] partes = jwt.split("\\.");
            if (partes.length < 2) return null;
            JsonNode payload = new ObjectMapper().readTree(
                    new String(Base64.getUrlDecoder().decode(partes[1]), StandardCharsets.UTF_8));
            return payload.hasNonNull("exp") ? Instant.ofEpochSecond(payload.get("exp").asLong()) : null;
        } catch (Exception e) {
            return null;
        }
    }

    // ===================== HTTP y token =====================

    /** GET autenticado que devuelve el arreglo "data". Ante 401 vuelve a autenticarse y reintenta una vez. */
    private JsonNode getData(String ruta) {
        try {
            return pedirData(ruta, obtenerToken());
        } catch (HttpClientErrorException.Unauthorized e) {
            logger.info("Fulltrack: token rechazado en {}; se inicia sesión de nuevo", ruta);
            invalidarToken();
            return pedirData(ruta, obtenerToken());
        }
    }

    private JsonNode pedirData(String ruta, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        ResponseEntity<String> resp = restTemplate.exchange(apiUrl + ruta, HttpMethod.GET,
                new HttpEntity<>(headers), String.class);
        try {
            JsonNode data = mapper.readTree(resp.getBody()).get("data");
            if (data == null || !data.isArray()) {
                throw new IllegalStateException("Fulltrack: respuesta sin arreglo 'data' en " + ruta);
            }
            return data;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Fulltrack: respuesta inválida en " + ruta, e);
        }
    }

    private synchronized String obtenerToken() {
        if (accessToken != null && expiraToken != null && Instant.now().plus(MARGEN_TOKEN).isBefore(expiraToken)) {
            return accessToken;
        }
        if (refreshToken != null) {
            try {
                guardarTokens(postAuth("/auth/refresh-token", Map.of("username", username, "refresh_token", refreshToken)));
                logger.info("Fulltrack: token renovado con refresh-token");
                return accessToken;
            } catch (Exception e) {
                logger.info("Fulltrack: no se pudo renovar el token ({}); se inicia sesión", e.getClass().getSimpleName());
            }
        }
        guardarTokens(postAuth("/auth/login", Map.of("username", username, "password", password)));
        logger.info("Fulltrack: sesión iniciada");
        return accessToken;
    }

    private synchronized void invalidarToken() {
        accessToken = null;
        refreshToken = null;
        expiraToken = null;
    }

    private JsonNode postAuth(String ruta, Map<String, String> cuerpo) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> resp = restTemplate.exchange(apiUrl + ruta, HttpMethod.POST,
                new HttpEntity<>(cuerpo, headers), String.class);
        try {
            JsonNode json = mapper.readTree(resp.getBody());
            if (json == null || !json.hasNonNull("access_token")) {
                throw new IllegalStateException("Fulltrack: " + ruta + " no devolvió access_token");
            }
            return json;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Fulltrack: respuesta inválida en " + ruta, e);
        }
    }

    private void guardarTokens(JsonNode json) {
        accessToken = json.get("access_token").asText();
        if (json.hasNonNull("refresh_token")) {
            refreshToken = json.get("refresh_token").asText();
        }
        Instant exp = expiracionJwt(accessToken);
        expiraToken = exp != null ? exp : Instant.now().plus(VIGENCIA_POR_DEFECTO);
    }

    private static String texto(JsonNode nodo, String campo) {
        JsonNode v = nodo.get(campo);
        if (v == null || v.isNull()) return null;
        String s = v.asText().trim();
        return s.isEmpty() ? null : s;
    }
}
