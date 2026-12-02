package com.tss.tssmanager_backend.service;

import com.tss.tssmanager_backend.exception.ResourceNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;

import static org.junit.jupiter.api.Assertions.*;

class ComprobantePagoServiceTest {

    private final ComprobantePagoService service = new ComprobantePagoService();

    private static MockMultipartFile archivo(String nombre, String tipo, int bytes) {
        return new MockMultipartFile("comprobante", nombre, tipo, new byte[bytes]);
    }

    @Test
    void tamanoMayorA10MbSeRechazaConElMensajeDeCxC() {
        MockMultipartFile grande = archivo("c.pdf", "application/pdf", (int) ComprobantePagoService.TAMANO_MAXIMO_BYTES + 1);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> service.validarTamano(grande));
        assertEquals("El archivo no debe exceder 10MB", e.getMessage());
    }

    @Test
    void tamanoExactoDe10MbSeAcepta() {
        MockMultipartFile limite = archivo("c.pdf", "application/pdf", (int) ComprobantePagoService.TAMANO_MAXIMO_BYTES);
        assertDoesNotThrow(() -> service.validarTamano(limite));
    }

    @Test
    void pdfValidoSeAcepta() {
        assertDoesNotThrow(() -> service.validarPdf(archivo("c.pdf", "application/pdf", 10)));
    }

    @Test
    void archivoQueNoEsPdfSeRechaza() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> service.validarPdf(archivo("foto.png", "image/png", 10)));
        assertEquals("El archivo debe ser un PDF.", e.getMessage());
    }

    @Test
    void pdfMuyGrandeSeRechaza() {
        MockMultipartFile grande = archivo("c.pdf", "application/pdf", (int) ComprobantePagoService.TAMANO_MAXIMO_BYTES + 1);
        assertThrows(IllegalArgumentException.class, () -> service.validarPdf(grande));
    }

    @Test
    void archivoVacioSeRechaza() {
        assertThrows(IllegalArgumentException.class, () -> service.validarPdf(archivo("c.pdf", "application/pdf", 0)));
    }

    @Test
    void descargarConservaLosMensajesDeCxC() {
        assertEquals("No se encontró el comprobante de pago asociado a esta cuenta.",
                assertThrows(ResourceNotFoundException.class, () -> service.descargar(null)).getMessage());
        assertEquals("No se encontró el comprobante de pago asociado a esta cuenta.",
                assertThrows(ResourceNotFoundException.class, () -> service.descargar("")).getMessage());
        assertEquals("El comprobante de pago no se pudo subir correctamente o está en proceso de subida.",
                assertThrows(ResourceNotFoundException.class, () -> service.descargar("ERROR_UPLOAD")).getMessage());
        assertEquals("El comprobante de pago no se pudo subir correctamente o está en proceso de subida.",
                assertThrows(ResourceNotFoundException.class, () -> service.descargar("UPLOADING")).getMessage());
        assertEquals("La URL del comprobante de pago no es válida.",
                assertThrows(ResourceNotFoundException.class, () -> service.descargar("ftp://x/c.pdf")).getMessage());
    }

    @Test
    void esDescargableSoloConUrlHttp() {
        assertTrue(ComprobantePagoService.esDescargable("http://res.cloudinary.com/x/c.pdf"));
        assertTrue(ComprobantePagoService.esDescargable("https://res.cloudinary.com/x/c.pdf"));
        assertFalse(ComprobantePagoService.esDescargable(null));
        assertFalse(ComprobantePagoService.esDescargable("ERROR_UPLOAD"));
        assertFalse(ComprobantePagoService.esDescargable("UPLOADING"));
    }

    @Test
    void nombreArchivoEsElUltimoSegmentoDeLaUrl() {
        assertEquals("comprobante_abc.pdf",
                ComprobantePagoService.nombreArchivo("http://res.cloudinary.com/raw/upload/v1/comprobante_abc.pdf"));
    }

    @Test
    void respuestaDescargaSinComprobanteDevuelve404() {
        assertEquals(HttpStatus.NOT_FOUND, service.respuestaDescarga(null).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, service.respuestaDescarga("ERROR_UPLOAD").getStatusCode());
    }
}
