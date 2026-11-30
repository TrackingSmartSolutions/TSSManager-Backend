package com.tss.tssmanager_backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

@Service
public class WhatsGpsService {

    @Value("${whatsgps.api.url}")
    private String apiUrl;
    @Value("${whatsgps.api.username}")
    private String username;
    @Value("${whatsgps.api.password}")
    private String password;

    // Rutas de la API nueva (gateway /web/api/<servicio>/...)
    private static final String PATH_LOGIN = "/web/api/user-service/user/login";
    private static final String PATH_MONITOR_CARS = "/web/api/device-service/structure/v2/getMonitorCars";
    private static final String PATH_ALARM_DETAIL = "/web/api/alarm-service/alarmSta/queryDetail";

    // Umbral de desfase entre última señal y último fix GPS
    private static final long DESFASE_GPS_MAX_MS = 10 * 60 * 1000L;

    // Códigos de tipo de alarma de WhatsGPS (confirmados en el portal)
    private static final String ALARMA_FALLA_ENERGIA = "2";
    private static final String ALARMA_BATERIA_BAJA = "3";

    // Ventana de búsqueda del historial de alertas
    private static final long MARGEN_ANTES_HB_MS = 24 * 60 * 60 * 1000L;
    private static final long MARGEN_DESPUES_HB_MS = 6 * 60 * 60 * 1000L;
    private static final long VENTANA_ALERTAS_MS = 72 * 60 * 60 * 1000L;
    private static final int PAGE_SIZE_ALERTAS = 100;
    private static final int HILOS_ALERTAS = 8;
    private static final boolean DEBUG_ALERTAS = false;

    // La API de alarmas entrega y espera fechas en UTC
    private static final String ZONA_API_ALERTAS = "UTC";

    private static final String TIME_ZONE_SECOND = "-21600"; // America/Mexico_City
    private static final String LANG = "es";

    private final RestTemplate restTemplate = crearRestTemplate();
    private final ObjectMapper mapper = new ObjectMapper();

    private static RestTemplate crearRestTemplate() {
        org.springframework.http.client.SimpleClientHttpRequestFactory factory =
                new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(30000);
        return new RestTemplate(factory);
    }


    private HttpHeaders headersComunes() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("clienttype", "pc");
        headers.set("accept-language", LANG);
        headers.set("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)");
        return headers;
    }

    private SimpleDateFormat sdfUtc() {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        sdf.setTimeZone(TimeZone.getTimeZone(ZONA_API_ALERTAS));
        return sdf;
    }

    private long parsearEpochMs(Object valor) {
        if (valor == null) return -1L;
        String s = String.valueOf(valor).trim();
        if (s.isEmpty() || "null".equals(s) || "0".equals(s)) return -1L;
        try {
            long v = Long.parseLong(s);
            return s.length() <= 10 ? v * 1000L : v;
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    private Map<String, String> parseExData(String exData) {
        Map<String, String> map = new HashMap<>();
        if (exData == null || exData.isEmpty() || "null".equals(exData)) return map;
        String[] pairs = exData.split(";");
        for (String pair : pairs) {
            String[] kv = pair.split("=");
            if (kv.length == 2) {
                map.put(kv[0].trim(), kv[1].trim());
            }
        }
        return map;
    }

    private Set<String> extraerCodigosAlarma(Object valor) {
        Set<String> codigos = new HashSet<>();
        if (valor == null) return codigos;

        String s = String.valueOf(valor).trim();
        if (s.isEmpty() || "null".equals(s)) return codigos;

        for (String parte : s.split("[^0-9]+")) {
            if (!parte.isEmpty()) {
                codigos.add(parte);
            }
        }
        return codigos;
    }

    private boolean esAccEncendido(Map<String, Object> eq) {
        Object v = eq.get("accStatus");
        if (v == null) return false;
        if (v instanceof Number) return ((Number) v).intValue() == 1;
        String s = String.valueOf(v).trim();
        return "1".equals(s) || "1.0".equals(s) || "true".equalsIgnoreCase(s);
    }


    public AuthData login() {
        String url = apiUrl + PATH_LOGIN;

        HttpHeaders headers = headersComunes();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);

        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("name", username);
        form.add("password", password);
        form.add("timeZoneSecond", TIME_ZONE_SECOND);
        form.add("lang", LANG);

        HttpEntity<MultiValueMap<String, String>> entity = new HttpEntity<>(form, headers);

        try {
            ResponseEntity<String> responseEntity =
                    restTemplate.exchange(url, HttpMethod.POST, entity, String.class);
            Map<String, Object> response = mapper.readValue(responseEntity.getBody(), Map.class);

            if (response != null && "1".equals(String.valueOf(response.get("ret")))) {
                Map<String, Object> data = (Map<String, Object>) response.get("data");
                String token = (String) data.get("token");
                String userId = String.valueOf(data.get("userId"));
                String entId = data.get("entId") != null
                        ? String.valueOf(data.get("entId"))
                        : userId;
                return new AuthData(token, userId, entId);
            }

            System.err.println("Login WhatsGPS sin éxito: " + responseEntity.getBody());
        } catch (Exception e) {
            System.err.println("Error en Login WhatsGPS: " + e.getMessage());
        }
        return null;
    }

    public List<Map<String, Object>> obtenerEstatusEquipos(Set<String> imeisExpirados) {
        AuthData auth = login();
        if (auth == null) return new ArrayList<>();

        List<Map<String, Object>> todosLosEquipos = obtenerMonitorCars(auth);
        procesarMotivosWhatsGps(todosLosEquipos, imeisExpirados);
        completarMotivosDesdeAlertas(auth, todosLosEquipos);

        return todosLosEquipos;
    }

    private List<Map<String, Object>> obtenerMonitorCars(AuthData auth) {
        List<Map<String, Object>> equipos = new ArrayList<>();
        Set<String> imeisVistos = new HashSet<>();

        HttpHeaders headers = headersComunes();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("token", auth.getToken());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("subFlag", 1);
        payload.put("targetEntId", auth.getEntId());
        payload.put("orderType", "0");
        payload.put("mapType", 2);
        payload.put("isQueryDeviceImage", 0);

        try {
            String json = mapper.writeValueAsString(payload);
            HttpEntity<String> entity = new HttpEntity<>(json, headers);

            ResponseEntity<String> response = restTemplate.exchange(
                    apiUrl + PATH_MONITOR_CARS, HttpMethod.POST, entity, String.class);

            Map<String, Object> body = mapper.readValue(response.getBody(), Map.class);

            if (body == null
                    || !"1".equals(String.valueOf(body.get("ret")))
                    || !(body.get("data") instanceof List)) {
                System.err.println("getMonitorCars sin éxito: " + response.getBody());
                return equipos;
            }

            List<Map<String, Object>> grupos = (List<Map<String, Object>>) body.get("data");

            for (Map<String, Object> grupo : grupos) {
                Object lista = grupo.get("monitorCarsVoList");
                if (!(lista instanceof List)) continue;

                for (Map<String, Object> vo : (List<Map<String, Object>>) lista) {
                    Map<String, Object> eq = aplanarEquipo(vo);

                    Object imeiObj = eq.get("imei");
                    String imei = imeiObj != null ? String.valueOf(imeiObj).trim() : null;
                    if (imei == null || imei.isEmpty()) continue;

                    // Un mismo equipo puede aparecer en más de un grupo
                    if (!imeisVistos.add(imei)) continue;

                    equipos.add(eq);
                }
            }
        } catch (Exception e) {
            System.err.println("Error consultando equipos WhatsGPS: " + e.getMessage());
        }

        return equipos;
    }


    private Map<String, Object> aplanarEquipo(Map<String, Object> vo) {
        Map<String, Object> eq = new HashMap<>();

        Object carStatus = vo.get("carStatus");
        if (carStatus instanceof Map) {
            eq.putAll((Map<String, Object>) carStatus);
        }

        Object imei = vo.get("imei");
        eq.put("imei", imei != null ? String.valueOf(imei).trim() : null);
        eq.put("machineName", vo.get("machineName"));
        eq.put("carNO", vo.get("carNO"));
        eq.put("entId", vo.get("entId"));
        eq.put("carId", vo.get("carId"));

        if (!eq.containsKey("online")) {
            eq.put("online", 0);
        }

        return eq;
    }

    private void procesarMotivosWhatsGps(List<Map<String, Object>> equipos, Set<String> imeisExpirados) {
        for (Map<String, Object> eq : equipos) {
            String imeiEq = eq.get("imei") != null ? String.valueOf(eq.get("imei")).trim() : null;

            if (imeiEq != null && imeisExpirados.contains(imeiEq)) {
                eq.put("motivoDetallado", "Expirado");
                eq.put("retrasado", false);
                continue;
            }

            boolean isOnline = "1".equals(String.valueOf(eq.get("online")));
            boolean retrasado = false;

            if (isOnline) {
                SimpleDateFormat sdfMx = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
                sdfMx.setTimeZone(TimeZone.getTimeZone("America/Mexico_City"));

                long heartTimeMs = parsearEpochMs(eq.get("heartTime"));
                long pointTimeMs = parsearEpochMs(eq.get("pointTime"));

                if (heartTimeMs > 0) {
                    eq.put("ultimaConexion", sdfMx.format(new Date(heartTimeMs)));
                }
                if (pointTimeMs > 0) {
                    eq.put("ultimoFix", sdfMx.format(new Date(pointTimeMs)));
                }

                boolean accEncendido = esAccEncendido(eq);
                eq.put("accEncendido", accEncendido);

                if (heartTimeMs > 0 && pointTimeMs > 0) {
                    long desfaseMs = Math.abs(heartTimeMs - pointTimeMs);
                    eq.put("desfaseMinutos", desfaseMs / 60000);
                    retrasado = accEncendido && desfaseMs > DESFASE_GPS_MAX_MS;
                } else if (heartTimeMs > 0) {
                    retrasado = accEncendido
                            && (System.currentTimeMillis() - heartTimeMs) > DESFASE_GPS_MAX_MS;
                }

                eq.put("retrasado", retrasado);
                eq.put("motivoDetallado", retrasado
                        ? "Reportando (Con retraso)"
                        : "Reportando normal (WhatsGPS)");
                continue;
            }

            Set<String> codigosAlarma = extraerCodigosAlarma(eq.get("alarm"));

            boolean isCorteEnergia = codigosAlarma.contains(ALARMA_FALLA_ENERGIA);
            boolean isBateriaBaja = codigosAlarma.contains(ALARMA_BATERIA_BAJA);

            if (!isBateriaBaja && eq.get("exData") != null) {
                String exData = String.valueOf(eq.get("exData"));
                Map<String, String> exDataMap = parseExData(exData);

                if (exDataMap.containsKey("power")) {
                    try {
                        if (Double.parseDouble(exDataMap.get("power")) < 15.0) {
                            isBateriaBaja = true;
                        }
                    } catch (NumberFormatException ignored) {}
                }
            }

            String motivo = "Sin reporte en plataforma";

            if (isCorteEnergia) {
                motivo = "Desconexión de fuente";
            } else if (isBateriaBaja) {
                motivo = "Batería interna baja";
            }

            eq.put("motivoDetallado", motivo);
            eq.put("retrasado", false);
        }
    }

    private void completarMotivosDesdeAlertas(AuthData auth, List<Map<String, Object>> equipos) {
        List<Map<String, Object>> pendientes = equipos.stream()
                .filter(eq -> "Sin reporte en plataforma".equals(eq.get("motivoDetallado")))
                .filter(eq -> eq.get("carId") != null)
                .collect(Collectors.toList());

        if (pendientes.isEmpty()) return;

        Map<String, String> alertaPorImei = new ConcurrentHashMap<>();
        ExecutorService pool = Executors.newFixedThreadPool(HILOS_ALERTAS);

        try {
            List<CompletableFuture<Void>> futures = pendientes.stream()
                    .map(eq -> CompletableFuture.runAsync(() -> {
                        String imei = String.valueOf(eq.get("imei")).trim();
                        String carId = String.valueOf(eq.get("carId")).trim();
                        String entId = eq.get("entId") != null
                                ? String.valueOf(eq.get("entId")).trim()
                                : auth.getEntId();
                        long heartTimeMs = parsearEpochMs(eq.get("heartTime"));

                        String tipo = obtenerAlertaReciente(auth, carId, entId, heartTimeMs);
                        if (tipo != null) {
                            alertaPorImei.put(imei, tipo);
                        }
                    }, pool))
                    .collect(Collectors.toList());

            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
        } finally {
            pool.shutdown();
        }

        if (alertaPorImei.isEmpty()) return;

        for (Map<String, Object> eq : equipos) {
            if (!"Sin reporte en plataforma".equals(eq.get("motivoDetallado"))) continue;

            String imei = eq.get("imei") != null ? String.valueOf(eq.get("imei")).trim() : null;
            if (imei == null) continue;

            String tipo = alertaPorImei.get(imei);
            if ("power_cut".equals(tipo)) {
                eq.put("motivoDetallado", "Desconexión de fuente");
            } else if ("low_battery".equals(tipo)) {
                eq.put("motivoDetallado", "Batería interna baja");
            }
        }
    }

    private String obtenerAlertaReciente(AuthData auth, String carId, String entId, long heartTimeMs) {
        if (carId == null || carId.isEmpty() || "null".equals(carId)) return null;

        long ahora = System.currentTimeMillis();
        long limiteInferior;
        long limiteSuperior;

        if (heartTimeMs > 0) {
            limiteInferior = heartTimeMs - MARGEN_ANTES_HB_MS;
            limiteSuperior = Math.min(ahora, heartTimeMs + MARGEN_DESPUES_HB_MS);
        } else {
            limiteInferior = ahora - VENTANA_ALERTAS_MS;
            limiteSuperior = ahora;
        }

        SimpleDateFormat sdf = sdfUtc();
        String startTime = sdf.format(new Date(limiteInferior));
        String endTime = sdf.format(new Date(limiteSuperior));

        HttpHeaders headers = headersComunes();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        headers.set("token", auth.getToken());

        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("carId", carId);
        form.add("entId", entId);
        form.add("alarmTypes", ALARMA_FALLA_ENERGIA + "," + ALARMA_BATERIA_BAJA);
        form.add("mapType", "2");
        form.add("pageIndex", "1");
        form.add("pageSize", String.valueOf(PAGE_SIZE_ALERTAS));
        form.add("startTime", startTime);
        form.add("endTime", endTime);

        long tsCorte = -1;
        long tsBateria = -1;

        try {
            HttpEntity<MultiValueMap<String, String>> entity = new HttpEntity<>(form, headers);
            ResponseEntity<String> response = restTemplate.exchange(
                    apiUrl + PATH_ALARM_DETAIL, HttpMethod.POST, entity, String.class);

            if (DEBUG_ALERTAS) {
                System.out.println("[WG-ALERTAS] carId=" + carId
                        + " rango=[" + startTime + " -> " + endTime + "] raw=" + response.getBody());
            }

            Map<String, Object> body = mapper.readValue(response.getBody(), Map.class);

            if (body == null
                    || !"1".equals(String.valueOf(body.get("ret")))
                    || !(body.get("data") instanceof List)) {
                return null;
            }

            List<Map<String, Object>> alertas = (List<Map<String, Object>>) body.get("data");

            for (Map<String, Object> alerta : alertas) {
                Object tipoObj = alerta.get("alarmType");
                Object tiempoObj = alerta.get("alarmTime");
                if (tipoObj == null || tiempoObj == null) continue;

                long ts;
                try {
                    ts = sdf.parse(String.valueOf(tiempoObj).trim()).getTime();
                } catch (Exception e) {
                    continue;
                }

                String tipo = String.valueOf(tipoObj).trim();

                if (ALARMA_FALLA_ENERGIA.equals(tipo)) {
                    if (ts > tsCorte) tsCorte = ts;
                } else if (ALARMA_BATERIA_BAJA.equals(tipo)) {
                    if (ts > tsBateria) tsBateria = ts;
                }
            }
        } catch (Exception e) {
            System.err.println("Error consultando alertas WhatsGPS (carId " + carId + "): " + e.getMessage());
            return null;
        }

        if (tsCorte >= 0 && tsCorte >= tsBateria) return "power_cut";
        if (tsBateria >= 0) return "low_battery";
        return null;
    }

    private static class AuthData {
        private final String token;
        private final String userId;
        private final String entId;

        public AuthData(String token, String userId, String entId) {
            this.token = token;
            this.userId = userId;
            this.entId = entId;
        }

        public String getToken() { return token; }
        public String getUserId() { return userId; }
        public String getEntId() { return entId; }
    }
}