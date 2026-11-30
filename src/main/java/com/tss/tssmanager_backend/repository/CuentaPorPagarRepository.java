package com.tss.tssmanager_backend.repository;

import com.tss.tssmanager_backend.entity.CuentaPorPagar;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import java.util.Optional;


import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public interface CuentaPorPagarRepository extends JpaRepository<CuentaPorPagar, Integer> {
    boolean existsByTransaccionIdAndEstatusNot(Integer transaccionId, String estatus);
    @Query("SELECT c FROM CuentaPorPagar c WHERE c.fechaPago BETWEEN :start AND :end")
    List<CuentaPorPagar> findByFechaPagoBetween(@Param("start") LocalDate start, @Param("end") LocalDate end);
    List<CuentaPorPagar> findByTransaccionId(Integer transaccionId);
    List<CuentaPorPagar> findAllByOrderByFechaPagoAsc();
    List<CuentaPorPagar> findBySimId(Integer simId);

    @Query("SELECT c FROM CuentaPorPagar c WHERE c.fechaPago BETWEEN :start AND :end AND c.estatus != :estatus")
    List<CuentaPorPagar> findByFechaPagoBetweenAndEstatusNot(
            @Param("start") LocalDate start,
            @Param("end") LocalDate end,
            @Param("estatus") String estatus);

    @Query("SELECT c FROM CuentaPorPagar c WHERE c.fechaPago < :hoy AND c.estatus = :estatus")
    List<CuentaPorPagar> findByFechaPagoBeforeAndEstatus(
            @Param("hoy") LocalDate hoy,
            @Param("estatus") String estatus
    );
    List<CuentaPorPagar> findByFechaPagoAndEstatusNot(LocalDate fechaPago, String estatus);
    List<CuentaPorPagar> findByEstatus(String estatus);
    List<CuentaPorPagar> findByFechaPagoAndEstatusIn(LocalDate fechaPago, List<String> estatus);
    List<CuentaPorPagar> findByEstatusIn(List<String> estatus);
    @Query("""
        SELECT c FROM CuentaPorPagar c 
        JOIN FETCH c.transaccion t
        JOIN FETCH t.cuenta cu
        LEFT JOIN FETCH t.categoria cat
        WHERE (:estatus IS NULL OR c.estatus = :estatus)
        ORDER BY c.fechaPago ASC
        """)
    List<CuentaPorPagar> findAllWithRelationsFiltered(@Param("estatus") String estatus);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM CuentaPorPagar c WHERE c.sim.id = :simId " +
            "AND c.estatus IN ('Pendiente', 'Vencida') " +
            "AND COALESCE(c.montoPagado, 0) = 0")
    int deleteBySimIdSinPagos(@Param("simId") Integer simId);

    @Modifying
    @Query("UPDATE CuentaPorPagar c SET c.monto = :nuevoMonto, c.saldoPendiente = :nuevoMonto - COALESCE(c.montoPagado, 0) WHERE c.sim.id = :simId AND c.estatus IN ('Pendiente', 'En proceso')")
    void actualizarMontoPorSim(@Param("simId") Integer simId, @Param("nuevoMonto") BigDecimal nuevoMonto);

    @Query("SELECT c FROM CuentaPorPagar c WHERE c.sim.id = :simId AND c.estatus IN ('Pendiente', 'En proceso')")
    List<CuentaPorPagar> findCuentasPendientesPorSim(@Param("simId") Integer simId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM CuentaPorPagar c WHERE c.id = :id")
    Optional<CuentaPorPagar> findByIdForUpdate(@Param("id") Integer id);

    @Query("SELECT COUNT(c) FROM CuentaPorPagar c " +
            "WHERE c.sim.id = :simId AND c.estatus <> 'Pagado'")
    long countCuentasAbiertasPorSim(@Param("simId") Integer simId);

    /** TSS-008: CxP por pagar (Pendiente, En proceso, Vencida) de SIM de una tarifa con fecha hasta {@code fechaLimite}. */
    @Query("""
        SELECT c FROM CuentaPorPagar c
        JOIN FETCH c.sim s
        JOIN FETCH c.cuenta cu
        WHERE s.tarifa = :tarifa
          AND c.estatus IN ('Pendiente', 'En proceso', 'Vencida')
          AND c.fechaPago <= :fechaLimite
        ORDER BY c.fechaPago ASC, s.numero ASC, c.id ASC
        """)
    List<CuentaPorPagar> findPorPagarPorTarifaHasta(
            @Param("tarifa") com.tss.tssmanager_backend.enums.TarifaSimEnum tarifa,
            @Param("fechaLimite") LocalDate fechaLimite);

    /** TSS-001 (ajuste único): CxP abiertas de las SIM de una tarifa. */
    @Query("""
        SELECT c FROM CuentaPorPagar c
        JOIN FETCH c.sim s
        WHERE s.tarifa = :tarifa
          AND c.estatus <> 'Pagado'
        ORDER BY s.numero ASC, c.fechaPago ASC
        """)
    List<CuentaPorPagar> findAbiertasPorTarifa(
            @Param("tarifa") com.tss.tssmanager_backend.enums.TarifaSimEnum tarifa);
}
