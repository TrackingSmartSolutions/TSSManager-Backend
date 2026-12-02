package com.tss.tssmanager_backend.service;

import com.cloudinary.Cloudinary;
import com.tss.tssmanager_backend.config.CloudinaryConfig;
import com.tss.tssmanager_backend.exception.ResourceNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

/**
 * Almacenamiento compartido de comprobantes de pago (CxC y CxP) en Cloudinary.
 * No abre transacciones: quien lo llama decide si la operación va dentro o fuera de una.
 */
@Service
public class ComprobantePagoService {

    private static final Logger logger = LoggerFactory.getLogger(ComprobantePagoService.class);

    static final long TAMANO_MAXIMO_BYTES = 10 * 1024 * 1024;
    static final String ERROR_UPLOAD = "ERROR_UPLOAD";
    static final String UPLOADING = "UPLOADING";

    @Autowired
    private CloudinaryConfig cloudinaryConfig;

    public record ArchivoSubido(String url, String publicId) {
    }

    public void validarTamano(MultipartFile comprobante) {
        if (comprobante.getSize() > TAMANO_MAXIMO_BYTES) {
            throw new IllegalArgumentException("El archivo no debe exceder 10MB");
        }
    }

    public void validarPdf(MultipartFile comprobante) {
        if (comprobante == null || comprobante.isEmpty()) {
            throw new IllegalArgumentException("El comprobante está vacío.");
        }
        String tipo = comprobante.getContentType();
        String nombre = comprobante.getOriginalFilename();
        boolean esPdf = "application/pdf".equalsIgnoreCase(tipo)
                || (nombre != null && nombre.toLowerCase().endsWith(".pdf"));
        if (!esPdf) {
            throw new IllegalArgumentException("El archivo debe ser un PDF.");
        }
        validarTamano(comprobante);
    }

    public ArchivoSubido subir(MultipartFile comprobante) throws Exception {
        Cloudinary cloudinary = cloudinaryConfig.cloudinary();
        Map<String, Object> uploadOptions = Map.of(
                "resource_type", "raw",
                "timeout", 30,
                "chunk_size", 6000000,
                "use_filename", true,
                "unique_filename", true
        );

        Map uploadResult = cloudinary.uploader().upload(comprobante.getBytes(), uploadOptions);
        String url = uploadResult.get("url").toString();
        Object publicId = uploadResult.get("public_id");
        return new ArchivoSubido(url, publicId != null ? publicId.toString() : null);
    }

    public void eliminar(ArchivoSubido archivo) {
        if (archivo == null || archivo.publicId() == null) {
            return;
        }
        try {
            cloudinaryConfig.cloudinary().uploader().destroy(archivo.publicId(), Map.of("resource_type", "raw"));
            logger.info("Comprobante {} eliminado de Cloudinary", archivo.publicId());
        } catch (Exception e) {
            logger.error("No se pudo eliminar el comprobante {} de Cloudinary", archivo.publicId(), e);
        }
    }

    public static boolean esDescargable(String url) {
        return url != null && (url.startsWith("http://") || url.startsWith("https://"));
    }

    public static String nombreArchivo(String url) {
        String[] urlParts = url.split("/");
        return urlParts.length > 0 ? urlParts[urlParts.length - 1] : "comprobante_pago.pdf";
    }

    /** Descarga el comprobante como adjunto PDF; 404 si no hay uno descargable, 500 si Cloudinary falla. */
    public ResponseEntity<byte[]> respuestaDescarga(String comprobantePagoUrl) {
        if (!esDescargable(comprobantePagoUrl)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        try {
            byte[] fileContent = descargar(comprobantePagoUrl);
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_PDF);
            headers.setContentDispositionFormData("attachment", nombreArchivo(comprobantePagoUrl));
            headers.setContentLength(fileContent.length);
            return new ResponseEntity<>(fileContent, headers, HttpStatus.OK);
        } catch (Exception e) {
            logger.error("Error al descargar el comprobante {}", comprobantePagoUrl, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    public byte[] descargar(String comprobantePagoUrl) throws Exception {
        if (comprobantePagoUrl == null || comprobantePagoUrl.isEmpty()) {
            throw new ResourceNotFoundException("No se encontró el comprobante de pago asociado a esta cuenta.");
        }

        if (ERROR_UPLOAD.equals(comprobantePagoUrl) || UPLOADING.equals(comprobantePagoUrl)) {
            throw new ResourceNotFoundException("El comprobante de pago no se pudo subir correctamente o está en proceso de subida.");
        }

        if (!esDescargable(comprobantePagoUrl)) {
            throw new ResourceNotFoundException("La URL del comprobante de pago no es válida.");
        }

        java.net.URL url = new java.net.URL(comprobantePagoUrl);
        java.net.HttpURLConnection connection = (java.net.HttpURLConnection) url.openConnection();
        connection.setRequestMethod("GET");
        connection.connect();

        if (connection.getResponseCode() != 200) {
            throw new Exception("Error al acceder al archivo en Cloudinary: " + connection.getResponseMessage());
        }

        byte[] fileContent = connection.getInputStream().readAllBytes();
        connection.disconnect();

        return fileContent;
    }
}
