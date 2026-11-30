package com.tss.tssmanager_backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.util.DigestUtils;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

@Service
public class TracksolidService {

    @Value("${tracksolid.api.url}")
    private String apiUrl;
    @Value("${tracksolid.api.account}")
    private String account;
    @Value("${tracksolid.api.password.md5}")
    private String passwordMd5;
    @Value("${tracksolid.api.appKey}")
    private String appKey;
    @Value("${tracksolid.api.appSecret}")
    private String appSecret;

    private final RestTemplate restTemplate = crearRestTemplate();

    private static RestTemplate crearRestTemplate() {
        org.springframework.http.client.SimpleClientHttpRequestFactory factory =
                new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(15000);
        return new RestTemplate(factory);
    }
    private final ObjectMapper mapper = new ObjectMapper();

    private static final String ZONA_CUENTA = "UTC";
    private static final long VENTANA_ALERTAS_MS = 72 * 60 * 60 * 1000L;
    private static final long MARGEN_ANTES_HB_MS = 24 * 60 * 60 * 1000L;
    private static final long MARGEN_DESPUES_HB_MS = 2 * 60 * 60 * 1000L;
    private static final long DESFASE_GPS_MAX_MS = 10 * 60 * 1000L;
    private static final String ZONA_API_UBICACION = "UTC";
    private static final int PAGE_SIZE_ALARMAS = 100;
    private static final int MAX_PAGINAS_ALARMAS = 5;
    private static final boolean DEBUG_ALARMAS = false;

    private SimpleDateFormat sdfCuenta() {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        sdf.setTimeZone(TimeZone.getTimeZone(ZONA_CUENTA));
        return sdf;
    }

    private SimpleDateFormat sdfUbicacion() {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        sdf.setTimeZone(TimeZone.getTimeZone(ZONA_API_UBICACION));
        return sdf;
    }

    private String generarFirma(Map<String, String> params) {
        TreeMap<String, String> sortedParams = new TreeMap<>(params);
        StringBuilder sb = new StringBuilder();
        sb.append(appSecret);
        for (Map.Entry<String, String> entry : sortedParams.entrySet()) {
            sb.append(entry.getKey()).append(entry.getValue());
        }
        sb.append(appSecret);
        return DigestUtils.md5DigestAsHex(sb.toString().getBytes()).toUpperCase();
    }

    private String getTimestamp() {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
        return sdf.format(new Date());
    }

    public String obtenerToken() {
        Map<String, String> params = new HashMap<>();
        params.put("method", "jimi.oauth.token.get");
        params.put("timestamp", getTimestamp());
        params.put("app_key", appKey);
        params.put("user_id", account);
        params.put("user_pwd_md5", passwordMd5);
        params.put("expires_in", "7200");
        params.put("format", "json");
        params.put("v", "1.0");
        params.put("sign_method", "md5");

        String sign = generarFirma(params);
        params.put("sign", sign);

        UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(apiUrl);
        params.forEach(builder::queryParam);

        try {
            URI uriFinal = builder.build().encode().toUri();
            String rawResponse = restTemplate.getForObject(uriFinal, String.class);
            Map<String, Object> response = mapper.readValue(rawResponse, Map.class);

            if (response != null && response.get("result") != null) {
                Map<String, Object> result = (Map<String, Object>) response.get("result");
                return (String) result.get("accessToken");
            }
        } catch (Exception e) {
            System.err.println("Error en Login Tracksolid: " + e.getMessage());
        }
        return null;
    }

    private List<String> obtenerCuentasRecursivas(String token) {
        List<String> cuentas = new ArrayList<>();
        cuentas.add(this.account);
        Map<String, String> params = new HashMap<>();
        params.put("method", "jimi.user.child.list");
        params.put("timestamp", getTimestamp());
        params.put("app_key", appKey);
        params.put("access_token", token);
        params.put("target", account);
        params.put("format", "json");
        params.put("v", "1.0");
        params.put("sign_method", "md5");
        String sign = generarFirma(params);
        params.put("sign", sign);

        UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(apiUrl);
        params.forEach(builder::queryParam);

        try {
            URI uriFinal = builder.build().encode().toUri();
            String rawResponse = restTemplate.getForObject(uriFinal, String.class);
            Map<String, Object> response = mapper.readValue(rawResponse, Map.class);

            if (response != null && response.get("result") != null) {
                List<Map<String, Object>> clientes = (List<Map<String, Object>>) response.get("result");
                for (Map<String, Object> cliente : clientes) {
                    String accountName = (String) cliente.get("account");
                    if (accountName != null && !accountName.trim().isEmpty()) {
                        cuentas.add(accountName);
                    }
                }
            }
        } catch (Exception e) {
            System.err.println("Error obteniendo subcuentas Tracksolid: " + e.getMessage());
        }
        return cuentas;
    }

    private boolean esAccEncendido(Map<String, Object> eq) {
        Object v = eq.get("accStatus");
        if (v == null) return false;
        String s = String.valueOf(v).trim();
        return "1".equals(s) || "1.0".equals(s) || "true".equalsIgnoreCase(s);
    }

    private void procesarMotivosTracksolid(List<Map<String, Object>> equipos, Set<String> imeisExpirados) {
        SimpleDateFormat sdfIn = sdfUbicacion();   // <-- UTC, no hora de cuenta

        SimpleDateFormat sdfMx = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        sdfMx.setTimeZone(TimeZone.getTimeZone("America/Mexico_City"));

        for (Map<String, Object> eq : equipos) {
            String imeiEq = eq.get("imei") != null ? String.valueOf(eq.get("imei")).trim() : null;
            if (imeiEq != null) eq.put("imei", imeiEq);

            long hbTimeMs = parsearFecha(eq.get("hbTime"), sdfIn);
            if (hbTimeMs > 0) {
                eq.put("hbTimeMs", hbTimeMs);
                eq.put("ultimaConexion", sdfMx.format(new Date(hbTimeMs)));
            }

            long gpsTimeMs = parsearFecha(eq.get("gpsTime"), sdfIn);
            if (gpsTimeMs > 0) {
                eq.put("gpsTimeMs", gpsTimeMs);
                eq.put("ultimoFix", sdfMx.format(new Date(gpsTimeMs)));
            }

            if (imeiEq != null && imeisExpirados.contains(imeiEq)) {
                eq.put("motivoDetallado", "Expirado");
                eq.put("retrasado", false);
                continue;
            }

            String status = String.valueOf(eq.get("status"));
            boolean isOnline = "1".equals(status) || "ONLINE".equalsIgnoreCase(status);

            if (isOnline) {
                boolean accEncendido = esAccEncendido(eq);
                eq.put("accEncendido", accEncendido);

                boolean retrasado = false;

                if (hbTimeMs > 0 && gpsTimeMs > 0) {
                    long desfaseMs = Math.abs(hbTimeMs - gpsTimeMs);
                    eq.put("desfaseMinutos", desfaseMs / 60000);
                    retrasado = accEncendido && desfaseMs > DESFASE_GPS_MAX_MS;
                } else if (hbTimeMs > 0) {
                    retrasado = accEncendido
                            && (System.currentTimeMillis() - hbTimeMs) > DESFASE_GPS_MAX_MS;
                }

                eq.put("retrasado", retrasado);
                eq.put("motivoDetallado", retrasado
                        ? "Reportando (Con retraso)"
                        : "Reportando normal (Tracksolid)");
                continue;
            }

            String expireFlag = String.valueOf(eq.get("expireFlag"));
            String powerValue = String.valueOf(eq.get("powerValue"));
            String electQuantity = String.valueOf(eq.get("electQuantity"));

            boolean isExpirado = "0".equals(expireFlag);
            boolean isCorteEnergia = "0".equals(powerValue) || "0.0".equals(powerValue);
            boolean isBateriaBaja = false;

            if (!"null".equals(electQuantity) && !electQuantity.isEmpty()) {
                try {
                    if (Double.parseDouble(electQuantity) < 15.0) {
                        isBateriaBaja = true;
                    }
                } catch (NumberFormatException ignored) {}
            }

            String motivo = "Sin reporte en plataforma";
            if (isExpirado) {
                motivo = "Expirado";
            } else if (isBateriaBaja) {
                motivo = "Batería interna baja";
            } else if (isCorteEnergia) {
                motivo = "Desconexión de fuente";
            }

            eq.put("motivoDetallado", motivo);
            eq.put("retrasado", false);
        }
    }


    private boolean esCorteEnergia(String lower) {
        if (lower.contains("power on") || lower.contains("power restore")
                || lower.contains("power supply on") || lower.contains("restored")
                || lower.contains("reconex") || lower.contains("restablec")) {
            return false;
        }
        return lower.contains("power cut off")
                || lower.contains("power off")
                || lower.contains("power cut")
                || lower.contains("cut off")
                || lower.contains("power failure")
                || lower.contains("external power")
                || lower.contains("corte de energ")
                || lower.contains("corte")
                || lower.contains("desconex");
    }

    private boolean esBateriaBaja(String lower) {
        return lower.contains("low battery") || lower.contains("battery low")
                || lower.contains("low power") || lower.contains("low voltage")
                || lower.contains("bateria baja") || lower.contains("batería baja");
    }

    private Map<String, String> obtenerAlertasRecientes(String token, String imei, long ultimaConexionMs) {
        Map<String, String> alertaPorImei = new HashMap<>();
        if (imei == null || imei.isEmpty()) return alertaPorImei;

        long ahora = System.currentTimeMillis();
        long limiteInferior;
        long limiteSuperior;

        if (ultimaConexionMs > 0) {
            limiteInferior = ultimaConexionMs - MARGEN_ANTES_HB_MS;
            limiteSuperior = Math.min(ahora, ultimaConexionMs + MARGEN_DESPUES_HB_MS);
        } else {
            limiteInferior = ahora - VENTANA_ALERTAS_MS;
            limiteSuperior = ahora;
        }

        SimpleDateFormat sdfReq = sdfCuenta();
        String beginTime = sdfReq.format(new Date(limiteInferior));
        String endTime = sdfReq.format(new Date(limiteSuperior));

        long tsCorte = -1;
        long tsBateria = -1;

        for (int pagina = 1; pagina <= MAX_PAGINAS_ALARMAS; pagina++) {
            Map<String, String> params = new HashMap<>();
            params.put("method", "jimi.device.alarm.list");
            params.put("timestamp", getTimestamp());
            params.put("app_key", appKey);
            params.put("access_token", token);
            params.put("imeis", imei);
            params.put("begin_time", beginTime);
            params.put("end_time", endTime);
            params.put("page_size", String.valueOf(PAGE_SIZE_ALARMAS));
            params.put("page_no", String.valueOf(pagina));
            params.put("format", "json");
            params.put("v", "1.0");
            params.put("sign_method", "md5");

            String sign = generarFirma(params);
            params.put("sign", sign);

            UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(apiUrl);
            params.forEach(builder::queryParam);

            List<Map<String, Object>> alertas;
            try {
                URI uriFinal = builder.build().encode().toUri();
                String rawResponse = restTemplate.postForObject(uriFinal, null, String.class);

                if (DEBUG_ALARMAS) {
                    System.out.println("[TS-ALARMAS] imei=" + imei + " pag=" + pagina
                            + " rango=[" + beginTime + " -> " + endTime + "] raw=" + rawResponse);
                }

                Map<String, Object> response = mapper.readValue(rawResponse, Map.class);
                if (response == null || response.get("result") == null) {
                    System.err.println("Alarmas Tracksolid sin resultado para " + imei + ": " + response);
                    break;
                }
                alertas = extraerLista(response.get("result"));
            } catch (Exception e) {
                System.err.println("Error consultando alertas para IMEI " + imei
                        + " (pág " + pagina + "): " + e.getMessage());
                break;
            }

            if (alertas.isEmpty()) break;

            SimpleDateFormat sdfIn = sdfCuenta();
            for (Map<String, Object> alerta : alertas) {
                Object nombreObj = primerNoNulo(alerta,
                        "alarmTypeName", "alarmName", "alarmDesc", "alarmType");
                Object tiempoObj = primerNoNulo(alerta,
                        "alertTime", "alarmTime", "deviceTime", "gpsTime", "createTime");
                if (nombreObj == null || tiempoObj == null) continue;

                long tsAlerta = parsearFecha(tiempoObj, sdfIn);
                if (tsAlerta < 0) continue;
                if (tsAlerta < limiteInferior || tsAlerta > limiteSuperior + 60000) continue;

                String lower = String.valueOf(nombreObj).toLowerCase();

                if (esCorteEnergia(lower)) {
                    if (tsAlerta > tsCorte) tsCorte = tsAlerta;
                } else if (esBateriaBaja(lower)) {
                    if (tsAlerta > tsBateria) tsBateria = tsAlerta;
                }
            }

            if (alertas.size() < PAGE_SIZE_ALARMAS) break;
        }

        if (tsCorte >= 0 && tsCorte >= tsBateria) {
            alertaPorImei.put(imei, "power_cut");
        } else if (tsBateria >= 0) {
            alertaPorImei.put(imei, "low_battery");
        }

        return alertaPorImei;
    }

    public List<Map<String, Object>> obtenerEstatusEquipos(Set<String> imeisExpirados) {
        String token = obtenerToken();
        if (token == null) {
            return new ArrayList<>();
        }

        List<String> cuentasAConsultar = obtenerCuentasRecursivas(token);
        List<Map<String, Object>> todosLosEquipos = new ArrayList<>();

        for (String targetAccount : cuentasAConsultar) {
            Map<String, String> params = new HashMap<>();
            params.put("method", "jimi.user.device.location.list");
            params.put("timestamp", getTimestamp());
            params.put("app_key", appKey);
            params.put("access_token", token);
            params.put("target", targetAccount);
            params.put("format", "json");
            params.put("v", "1.0");
            params.put("sign_method", "md5");
            params.put("page_size", "2000");
            params.put("page_no", "1");

            String sign = generarFirma(params);
            params.put("sign", sign);

            UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(apiUrl);
            params.forEach(builder::queryParam);

            try {
                URI uriFinal = builder.build().encode().toUri();
                String rawResponse = restTemplate.getForObject(uriFinal, String.class);
                Map<String, Object> response = mapper.readValue(rawResponse, Map.class);

                if (response != null && response.get("result") != null) {
                    Object resultObj = response.get("result");
                    List<Map<String, Object>> equiposExtraidos = new ArrayList<>();

                    if (resultObj instanceof List) {
                        equiposExtraidos = (List<Map<String, Object>>) resultObj;
                    } else if (resultObj instanceof Map) {
                        Map<String, Object> resultMap = (Map<String, Object>) resultObj;
                        if (resultMap.get("data") instanceof List) {
                            equiposExtraidos = (List<Map<String, Object>>) resultMap.get("data");
                        }
                    }
                    todosLosEquipos.addAll(equiposExtraidos);
                }
            } catch (Exception e) {
                System.err.println("Error consultando equipos Tracksolid para la cuenta " + targetAccount + ": " + e.getMessage());
            }
        }

        procesarMotivosTracksolid(todosLosEquipos, imeisExpirados);

        Map<String, String> alertasRecientes = new ConcurrentHashMap<>();

        Map<String, Long> imeisAConsultar = new LinkedHashMap<>();
        for (Map<String, Object> eq : todosLosEquipos) {
            if (!"Sin reporte en plataforma".equals(eq.get("motivoDetallado"))) continue;

            String imeiEq = eq.get("imei") != null ? String.valueOf(eq.get("imei")).trim() : null;
            if (imeiEq == null || imeiEq.isEmpty()) continue;

            Object hb = eq.get("hbTimeMs");
            long hbMs = (hb instanceof Number) ? ((Number) hb).longValue() : -1L;
            imeisAConsultar.merge(imeiEq, hbMs, Math::max);
        }

        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<CompletableFuture<Void>> futures = imeisAConsultar.entrySet().stream()
                    .map(entry -> CompletableFuture.runAsync(
                            () -> alertasRecientes.putAll(
                                    obtenerAlertasRecientes(token, entry.getKey(), entry.getValue())),
                            pool))
                    .collect(Collectors.toList());
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
        } finally {
            pool.shutdown();
        }

        if (!alertasRecientes.isEmpty()) {
            for (Map<String, Object> eq : todosLosEquipos) {
                if ("Sin reporte en plataforma".equals(eq.get("motivoDetallado"))) {
                    String imei = eq.get("imei") != null
                            ? String.valueOf(eq.get("imei")).trim()
                            : null;

                    if (imei != null && alertasRecientes.containsKey(imei)) {
                        String alarmType = alertasRecientes.get(imei);

                        if ("power_cut".equals(alarmType)) {
                            eq.put("motivoDetallado", "Desconexión de fuente");
                        } else if ("low_battery".equals(alarmType)) {
                            eq.put("motivoDetallado", "Batería interna baja");
                        }
                    }
                }
            }
        }

        return todosLosEquipos;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> extraerLista(Object resultObj) {
        if (resultObj instanceof List) return (List<Map<String, Object>>) resultObj;
        if (resultObj instanceof Map) {
            Map<String, Object> m = (Map<String, Object>) resultObj;
            if (m.get("data") instanceof List) return (List<Map<String, Object>>) m.get("data");
            if (m.get("list") instanceof List) return (List<Map<String, Object>>) m.get("list");
        }
        return new ArrayList<>();
    }

    private Object primerNoNulo(Map<String, Object> mapa, String... claves) {
        for (String clave : claves) {
            Object v = mapa.get(clave);
            if (v == null) continue;
            String s = String.valueOf(v).trim();
            if (!s.isEmpty() && !"null".equals(s)) return v;
        }
        return null;
    }

    private long parsearFecha(Object valor, SimpleDateFormat sdf) {
        if (valor == null) return -1L;
        String s = String.valueOf(valor).trim();
        if (s.matches("\\d{13}")) return Long.parseLong(s);
        if (s.matches("\\d{10}")) return Long.parseLong(s) * 1000L;
        try {
            return sdf.parse(s).getTime();
        } catch (Exception e) {
            return -1L;
        }
    }
}