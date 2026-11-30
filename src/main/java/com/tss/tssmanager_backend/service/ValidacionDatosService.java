package com.tss.tssmanager_backend.service;

import com.tss.tssmanager_backend.dto.ValidacionSimCxPDTO;
import com.tss.tssmanager_backend.entity.CuentaPorPagar;
import com.tss.tssmanager_backend.entity.Empresa;
import com.tss.tssmanager_backend.entity.Equipo;
import com.tss.tssmanager_backend.entity.Sim;
import com.tss.tssmanager_backend.enums.ResponsableSimEnum;
import com.tss.tssmanager_backend.repository.CuentaPorPagarRepository;
import com.tss.tssmanager_backend.repository.EmpresaRepository;
import com.tss.tssmanager_backend.repository.SimRepository;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class ValidacionDatosService {

    @Autowired private SimRepository simRepository;
    @Autowired private CuentaPorPagarRepository cuentaPorPagarRepository;
    @Autowired private EmpresaRepository empresaRepository;

    private String determinarClienteReal(Equipo equipo) {
        if (equipo == null) return "SIN_EQUIPO";
        if (equipo.getClienteId() != null) {
            Optional<Empresa> emp = empresaRepository.findById(equipo.getClienteId());
            if (emp.isPresent()) return emp.get().getNombre();
        }
        if (equipo.getClienteDefault() != null && !equipo.getClienteDefault().isEmpty()) {
            return equipo.getClienteDefault();
        }
        return "AG";
    }

    @Transactional(readOnly = true)
    public List<ValidacionSimCxPDTO> analizar() {
        List<Sim> sims = simRepository.findAllWithEquipo().stream()
                .filter(s -> s.getResponsable() == ResponsableSimEnum.TSS)
                .collect(Collectors.toList());

        List<ValidacionSimCxPDTO> resultado = new ArrayList<>();

        for (Sim sim : sims) {
            ValidacionSimCxPDTO dto = new ValidacionSimCxPDTO();
            dto.setNumeroSim(sim.getNumero());
            dto.setTarifa(sim.getTarifa() != null ? sim.getTarifa().name() : "");
            dto.setResponsable(sim.getResponsable() != null ? sim.getResponsable().name() : "");
            dto.setRecargaSim(sim.getRecarga());
            dto.setVigenciaSim(sim.getVigencia() != null ? sim.getVigencia().toString() : "");

            Equipo equipo = sim.getEquipo();
            if (equipo != null) {
                dto.setEquipoImei(equipo.getImei());
                dto.setEquipoNombre(equipo.getNombre());
                dto.setEquipoEstatus(equipo.getEstatus() != null ? equipo.getEstatus().name() : "");
            }

            String clienteReal = determinarClienteReal(equipo);
            dto.setClienteRealEquipo(equipo != null ? clienteReal : "");

            List<CuentaPorPagar> cuentas = cuentaPorPagarRepository.findBySimId(sim.getId());
            dto.setNumCuentasPagar(cuentas.size());

            Set<String> cuentasCxP = new LinkedHashSet<>();
            List<String> folios = new ArrayList<>();
            for (CuentaPorPagar c : cuentas) {
                if (!"Pagado".equals(c.getEstatus()) && c.getCuenta() != null) {
                    cuentasCxP.add(c.getCuenta().getNombre());
                }
                if (c.getFolio() != null) folios.add(c.getFolio());
            }
            dto.setCuentaEnCxP(String.join(" | ", cuentasCxP));
            dto.setFoliosCxP(String.join(", ", folios));

            if (cuentas.isEmpty()) {
                dto.setResultado("SIN_CXP");
                dto.setDetalle("La SIM no tiene cuentas por pagar asociadas.");
            } else if (equipo == null) {
                boolean todasBN = cuentasCxP.isEmpty() || cuentasCxP.stream().allMatch("BN"::equals);
                dto.setResultado(todasBN ? "OK" : "SIN_EQUIPO");
                dto.setDetalle(todasBN
                        ? "SIM sin equipo; CxP en BN (correcto)."
                        : "SIM sin equipo pero la CxP no está en BN.");
            } else if (cuentasCxP.isEmpty()) {
                dto.setResultado("REVISAR");
                dto.setDetalle("Solo hay cuentas pagadas; verificar histórico.");
            } else if (cuentasCxP.size() == 1 && cuentasCxP.contains(clienteReal)) {
                dto.setResultado("OK");
                dto.setDetalle("La CxP coincide con el dueño del equipo.");
            } else {
                dto.setResultado("DIFIERE");
                dto.setDetalle("CxP muestra [" + String.join(", ", cuentasCxP)
                        + "] pero el dueño real es [" + clienteReal + "].");
            }

            resultado.add(dto);
        }

        resultado.sort(Comparator.comparingInt(d -> {
            switch (d.getResultado()) {
                case "DIFIERE": return 0;
                case "SIN_EQUIPO": return 1;
                case "REVISAR": return 2;
                case "SIN_CXP": return 3;
                default: return 4;
            }
        }));

        return resultado;
    }

    @Transactional(readOnly = true)
    public byte[] generarReporteExcel() throws IOException {
        List<ValidacionSimCxPDTO> datos = analizar();

        try (XSSFWorkbook wb = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            Font fontTituloBlanco = wb.createFont();
            fontTituloBlanco.setBold(true);
            fontTituloBlanco.setColor(IndexedColors.WHITE.getIndex());
            fontTituloBlanco.setFontHeightInPoints((short) 11);

            Font fontBold = wb.createFont();
            fontBold.setBold(true);

            CellStyle header = wb.createCellStyle();
            header.setFillForegroundColor(new org.apache.poi.xssf.usermodel.XSSFColor(
                    new java.awt.Color(31, 56, 100), null));
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            header.setFont(fontTituloBlanco);
            header.setAlignment(HorizontalAlignment.CENTER);
            header.setVerticalAlignment(VerticalAlignment.CENTER);
            aplicarBordes(header);

            CellStyle base = wb.createCellStyle();
            aplicarBordes(base);
            base.setVerticalAlignment(VerticalAlignment.CENTER);

            CellStyle estOK = clonarConColor(wb, base, new java.awt.Color(198, 239, 206));
            CellStyle estDifiere = clonarConColor(wb, base, new java.awt.Color(255, 199, 206));
            CellStyle estSinEquipo = clonarConColor(wb, base, new java.awt.Color(255, 235, 156));
            CellStyle estRevisar = clonarConColor(wb, base, new java.awt.Color(255, 235, 156));
            CellStyle estSinCxP = clonarConColor(wb, base, new java.awt.Color(217, 217, 217));

            Sheet resumen = wb.createSheet("Resumen");
            crearHojaResumen(wb, resumen, datos, header, base, fontBold);

            Sheet detalle = wb.createSheet("Detalle");
            String[] cols = {"# SIM", "Tarifa", "Recarga", "Vigencia", "IMEI Equipo",
                    "Nombre Equipo", "Estatus", "Cliente REAL (equipo)",
                    "Cliente en CxP", "# CxP", "Folios", "Resultado", "Detalle"};

            Row hr = detalle.createRow(0);
            hr.setHeightInPoints(22);
            for (int i = 0; i < cols.length; i++) {
                Cell c = hr.createCell(i);
                c.setCellValue(cols[i]);
                c.setCellStyle(header);
            }

            int r = 1;
            for (ValidacionSimCxPDTO d : datos) {
                Row row = detalle.createRow(r++);
                CellStyle estiloFila;
                switch (d.getResultado()) {
                    case "OK": estiloFila = estOK; break;
                    case "DIFIERE": estiloFila = estDifiere; break;
                    case "SIN_EQUIPO": estiloFila = estSinEquipo; break;
                    case "REVISAR": estiloFila = estRevisar; break;
                    default: estiloFila = estSinCxP; break;
                }
                setCell(row, 0, d.getNumeroSim(), base);
                setCell(row, 1, d.getTarifa(), base);
                setCell(row, 2, d.getRecargaSim() != null ? d.getRecargaSim().toString() : "", base);
                setCell(row, 3, d.getVigenciaSim(), base);
                setCell(row, 4, d.getEquipoImei(), base);
                setCell(row, 5, d.getEquipoNombre(), base);
                setCell(row, 6, d.getEquipoEstatus(), base);
                setCell(row, 7, d.getClienteRealEquipo(), base);
                setCell(row, 8, d.getCuentaEnCxP(), base);
                setCell(row, 9, d.getNumCuentasPagar() != null ? d.getNumCuentasPagar().toString() : "0", base);
                setCell(row, 10, d.getFoliosCxP(), base);
                setCell(row, 11, d.getResultado(), estiloFila);
                setCell(row, 12, d.getDetalle(), base);
            }

            detalle.createFreezePane(0, 1);
            detalle.setAutoFilter(new CellRangeAddress(0, 0, 0, cols.length - 1));
            int[] anchos = {3200, 3200, 2200, 3000, 4200, 5200, 2600, 6000, 6000, 1600, 5000, 3000, 9000};
            for (int i = 0; i < anchos.length; i++) detalle.setColumnWidth(i, anchos[i]);
            Sheet hojaDiscrepancia = wb.createSheet("CxP con discrepancia");
            crearHojaCxPDiscrepancia(wb, hojaDiscrepancia, header, base, estDifiere, estOK);

            wb.write(out);
            return out.toByteArray();
        }
    }

    private void crearHojaCxPDiscrepancia(XSSFWorkbook wb, Sheet sheet,
                                          CellStyle header, CellStyle base,
                                          CellStyle estDifiere, CellStyle estOK) {
        String[] cols = {"Folio", "Estatus CxP", "Monto", "# SIM",
                "IMEI Equipo", "Nombre Equipo", "Cliente en CxP",
                "Cliente REAL (equipo)", "Resultado"};

        Row hr = sheet.createRow(0);
        hr.setHeightInPoints(22);
        for (int i = 0; i < cols.length; i++) {
            Cell c = hr.createCell(i);
            c.setCellValue(cols[i]);
            c.setCellStyle(header);
        }

        List<CuentaPorPagar> todas = cuentaPorPagarRepository.findAll();
        int r = 1;
        int discrepancias = 0;

        for (CuentaPorPagar cxp : todas) {
            Sim sim = cxp.getSim();
            if (sim == null) continue;

            if ("Pagado".equals(cxp.getEstatus())) continue;

            Equipo equipo = sim.getEquipo();
            String clienteReal = equipo != null ? determinarClienteReal(equipo) : "BN";
            String clienteCxP = cxp.getCuenta() != null ? cxp.getCuenta().getNombre() : "";

            boolean coincide = clienteReal.equals(clienteCxP);

            if (coincide) continue;

            discrepancias++;
            Row row = sheet.createRow(r++);
            setCell(row, 0, cxp.getFolio(), base);
            setCell(row, 1, cxp.getEstatus(), base);
            setCell(row, 2, cxp.getMonto() != null ? cxp.getMonto().toString() : "", base);
            setCell(row, 3, sim.getNumero(), base);
            setCell(row, 4, equipo != null ? equipo.getImei() : "", base);
            setCell(row, 5, equipo != null ? equipo.getNombre() : "(sin equipo)", base);
            setCell(row, 6, clienteCxP, base);
            setCell(row, 7, clienteReal, base);
            setCell(row, 8, "DIFIERE", estDifiere);
        }

        if (discrepancias == 0) {
            Row row = sheet.createRow(1);
            Cell c = row.createCell(0);
            c.setCellValue("✓ No se encontraron cuentas por pagar con discrepancia. Todo correcto.");
            c.setCellStyle(estOK);
            sheet.addMergedRegion(new org.apache.poi.ss.util.CellRangeAddress(1, 1, 0, cols.length - 1));
        }

        sheet.createFreezePane(0, 1);
        sheet.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(0, 0, 0, cols.length - 1));
        int[] anchos = {3200, 3000, 2600, 3200, 4200, 5200, 6000, 6000, 3000};
        for (int i = 0; i < anchos.length; i++) sheet.setColumnWidth(i, anchos[i]);
    }

    private void crearHojaResumen(XSSFWorkbook wb, Sheet sheet, List<ValidacionSimCxPDTO> datos,
                                  CellStyle header, CellStyle base, Font fontBold) {
        long total = datos.size();
        long ok = datos.stream().filter(d -> "OK".equals(d.getResultado())).count();
        long difiere = datos.stream().filter(d -> "DIFIERE".equals(d.getResultado())).count();
        long sinEquipo = datos.stream().filter(d -> "SIN_EQUIPO".equals(d.getResultado())).count();
        long revisar = datos.stream().filter(d -> "REVISAR".equals(d.getResultado())).count();
        long sinCxP = datos.stream().filter(d -> "SIN_CXP".equals(d.getResultado())).count();

        CellStyle titulo = wb.createCellStyle();
        org.apache.poi.xssf.usermodel.XSSFFont ft = wb.createFont();
        ft.setBold(true);
        ft.setFontHeightInPoints((short) 16);
        ft.setColor(new org.apache.poi.xssf.usermodel.XSSFColor(new java.awt.Color(31, 56, 100), null));
        titulo.setFont(ft);

        Row rt = sheet.createRow(0);
        Cell ct = rt.createCell(0);
        ct.setCellValue("Reporte de Validación · SIMs / Equipos / Cuentas por Pagar");
        ct.setCellStyle(titulo);

        Row rf = sheet.createRow(1);
        rf.createCell(0).setCellValue("Generado: " +
                LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")));

        String[][] filas = {
                {"Indicador", "Cantidad"},
                {"Total de SIMs (TSS) analizadas", String.valueOf(total)},
                {"Correctas (OK)", String.valueOf(ok)},
                {"Con discrepancia (DIFIERE)", String.valueOf(difiere)},
                {"SIM sin equipo mal asignada", String.valueOf(sinEquipo)},
                {"Requieren revisión", String.valueOf(revisar)},
                {"Sin cuentas por pagar", String.valueOf(sinCxP)},
        };

        int r = 3;
        for (int i = 0; i < filas.length; i++) {
            Row row = sheet.createRow(r++);
            Cell a = row.createCell(0);
            Cell b = row.createCell(1);
            a.setCellValue(filas[i][0]);
            b.setCellValue(filas[i][1]);
            if (i == 0) { a.setCellStyle(header); b.setCellStyle(header); }
            else { a.setCellStyle(base); b.setCellStyle(base); }
        }

        // Base validable = las que sí tienen algo que comparar (excluye SIN_CXP)
        long validables = total - sinCxP;

        Row rp = sheet.createRow(r + 1);
        Cell cp = rp.createCell(0);
        cp.setCellValue("Salud de datos (OK / SIMs con CxP):");
        cp.setCellStyle(base);
        Cell cpv = rp.createCell(1);
        cpv.setCellValue(validables > 0
                ? String.format("%.1f%%", (ok * 100.0 / validables))
                : "N/A (ninguna SIM tiene CxP)");
        CellStyle destacado = wb.createCellStyle();
        destacado.cloneStyleFrom(base);
        destacado.setFont(fontBold);
        cpv.setCellStyle(destacado);

        Row rv = sheet.createRow(r + 2);
        Cell cv = rv.createCell(0);
        cv.setCellValue("SIMs con CxP (base de validación):");
        cv.setCellStyle(base);
        Cell cvv = rv.createCell(1);
        cvv.setCellValue(validables);
        cvv.setCellStyle(base);

        sheet.setColumnWidth(0, 12000);
        sheet.setColumnWidth(1, 5000);
    }

    private void aplicarBordes(CellStyle style) {
        style.setBorderTop(BorderStyle.THIN);
        style.setBorderBottom(BorderStyle.THIN);
        style.setBorderLeft(BorderStyle.THIN);
        style.setBorderRight(BorderStyle.THIN);
    }

    private CellStyle clonarConColor(XSSFWorkbook wb, CellStyle base, java.awt.Color color) {
        CellStyle s = wb.createCellStyle();
        s.cloneStyleFrom(base);
        ((org.apache.poi.xssf.usermodel.XSSFCellStyle) s).setFillForegroundColor(
                new org.apache.poi.xssf.usermodel.XSSFColor(color, null));
        s.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        s.setAlignment(HorizontalAlignment.CENTER);
        return s;
    }

    private void setCell(Row row, int col, String value, CellStyle style) {
        Cell c = row.createCell(col);
        c.setCellValue(value != null ? value : "");
        c.setCellStyle(style);
    }
}