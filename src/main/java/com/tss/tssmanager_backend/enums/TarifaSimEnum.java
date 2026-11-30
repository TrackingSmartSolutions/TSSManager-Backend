package com.tss.tssmanager_backend.enums;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Catálogo de tarifas de SIM.
 */
public enum TarifaSimEnum {

    POR_SEGUNDO("Por segundo", "Telcel", "TELCEL", Medicion.SALDO, Grupos.TELCEL, new BigDecimal("50.00"), null),
    SIN_LIMITE("Sin límite", "Telcel", "TELCEL", Medicion.DATOS, Grupos.TELCEL, new BigDecimal("50.00"), null),
    M2M_GLOBAL_15("M2M Global 15", "M2M", "M2M", Medicion.DATOS, 0, new BigDecimal("50.00"), 10),
    MOVISTAR_PRO_16("Movistar PRO 16", "Movistar", "MOVISTAR", Medicion.DATOS, 98, new BigDecimal("249.00"), 5);

    public enum Medicion { SALDO, DATOS }

    /** Grupos fijos (las constantes del enum no pueden referirse a sus propios campos estáticos). */
    private static final class Grupos {
        /** TSS-003: todas las SIM Telcel van en un solo grupo. */
        static final int TELCEL = 97;
    }

    public static final int GRUPO_TELCEL = Grupos.TELCEL;
    public static final int GRUPO_CLIENTES = 99;

    /**
     * Grupo que le corresponde a una SIM: 99 si es de un cliente; si es de TSS, el grupo fijo de su tarifa
     * (Telcel 97, M2M 0, Movistar 98).
     */
    public static int grupoPara(ResponsableSimEnum responsable, TarifaSimEnum tarifa) {
        if (responsable == ResponsableSimEnum.CLIENTE) {
            return GRUPO_CLIENTES;
        }
        if (tarifa == null || tarifa.getGrupoFijo() == null) {
            throw new IllegalStateException("La tarifa " + tarifa + " no tiene grupo asignado");
        }
        return tarifa.getGrupoFijo();
    }

    private final String etiqueta;
    private final String compania;
    private final String categoria;
    private final Medicion medicion;
    private final Integer grupoFijo;
    private final BigDecimal recargaDefault;
    /** Día del mes en que vencen las CxP y la vigencia de la SIM; null = ciclo de +30 días (Telcel). */
    private final Integer diaCorte;

    TarifaSimEnum(String etiqueta, String compania, String categoria,
                  Medicion medicion, Integer grupoFijo, BigDecimal recargaDefault, Integer diaCorte) {
        this.etiqueta = etiqueta;
        this.compania = compania;
        this.categoria = categoria;
        this.medicion = medicion;
        this.grupoFijo = grupoFijo;
        this.recargaDefault = recargaDefault;
        this.diaCorte = diaCorte;
    }

    public String getEtiqueta() { return etiqueta; }
    public String getCompania() { return compania; }
    public String getCategoria() { return categoria; }
    public Medicion getMedicion() { return medicion; }
    public Integer getGrupoFijo() { return grupoFijo; }
    public BigDecimal getRecargaDefault() { return recargaDefault; }

    public boolean tieneGrupoFijo() { return grupoFijo != null; }
    public boolean usaDatos() { return medicion == Medicion.DATOS; }
    public boolean usaSaldo() { return medicion == Medicion.SALDO; }

    public Integer getDiaCorte() { return diaCorte; }
    public boolean tieneDiaCorte() { return diaCorte != null; }

    /**
     * Día de corte del mes siguiente al de {@code base}.
     * Ej. M2M: 10-ene → 10-feb; 31-ene → 10-feb.
     */
    public LocalDate corteMesSiguiente(LocalDate base) {
        if (diaCorte == null) {
            throw new IllegalStateException("La tarifa " + name() + " no tiene día de corte");
        }
        return base.plusMonths(1).withDayOfMonth(diaCorte);
    }

    /**
     * Próximo día de corte a partir de {@code hoy} (inclusive).
     * Ej. M2M: 30-nov → 10-dic; 10-dic → 10-dic; 11-dic → 10-ene.
     */
    public LocalDate proximoCorteDesde(LocalDate hoy) {
        if (diaCorte == null) {
            throw new IllegalStateException("La tarifa " + name() + " no tiene día de corte");
        }
        return hoy.getDayOfMonth() <= diaCorte
                ? hoy.withDayOfMonth(diaCorte)
                : hoy.plusMonths(1).withDayOfMonth(diaCorte);
    }

    /** Vigencia renovada al pagar una CxP con fecha {@code fechaCxP}: solo avanza, nunca retrocede. */
    public LocalDate vigenciaRenovada(LocalDate vigenciaActual, LocalDate fechaCxP) {
        LocalDate calculada = corteMesSiguiente(fechaCxP);
        return (vigenciaActual != null && vigenciaActual.isAfter(calculada)) ? vigenciaActual : calculada;
    }


    public static Set<Integer> gruposReservados() {
        Set<Integer> reservados = Arrays.stream(values())
                .map(TarifaSimEnum::getGrupoFijo)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(HashSet::new));
        reservados.add(GRUPO_CLIENTES);
        return reservados;
    }
}