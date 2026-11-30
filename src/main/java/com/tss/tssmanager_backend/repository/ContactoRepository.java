package com.tss.tssmanager_backend.repository;

import com.tss.tssmanager_backend.entity.Contacto;
import com.tss.tssmanager_backend.enums.RolContactoEnum;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ContactoRepository extends JpaRepository<Contacto, Integer> {
    List<Contacto> findByFechaCreacionBetween(Instant fechaInicio, Instant fechaFin);
    long countByEmpresaId(Integer empresaId);
    List<Contacto> findByEmpresaId(Integer empresaId);
    List<Contacto> findByEmpresaIdAndRol(Integer empresaId, RolContactoEnum rol);
    List<Contacto> findByPropietario_Id(Integer propietarioId);

    @Modifying
    @Transactional
    @Query("DELETE FROM Contacto c WHERE c.propietario.id = :propietarioId")
    void deleteByPropietario_Id(@Param("propietarioId") Integer propietarioId);

    List<Contacto> findByNombreAndPropietario_Id(String nombre, Integer propietarioId);

    @Query("SELECT COUNT(c) FROM Contacto c " +
            "WHERE c.empresa.id = :empresaId " +
            "AND (:excludeId IS NULL OR c.id <> :excludeId) " +
            "AND LOWER(TRIM(c.nombre)) = LOWER(TRIM(:nombre))")
    long countByNombreEnEmpresa(@Param("empresaId") Integer empresaId,
                                @Param("nombre") String nombre,
                                @Param("excludeId") Integer excludeId);

    @Query("SELECT DISTINCT c FROM Contacto c JOIN c.correos cor " +
            "WHERE (:excludeId IS NULL OR c.id <> :excludeId) " +
            "AND LOWER(TRIM(cor.correo)) IN :correos")
    List<Contacto> findByCorreosIn(@Param("correos") List<String> correos,
                                   @Param("excludeId") Integer excludeId);

    @Query("SELECT DISTINCT c FROM Contacto c LEFT JOIN c.telefonos tel " +
            "WHERE (:excludeId IS NULL OR c.id <> :excludeId) " +
            "AND (TRIM(tel.telefono) IN :numeros OR TRIM(c.celular) IN :numeros)")
    List<Contacto> findByNumerosIn(@Param("numeros") List<String> numeros,
                                   @Param("excludeId") Integer excludeId);

}