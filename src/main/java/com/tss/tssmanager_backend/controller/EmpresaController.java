package com.tss.tssmanager_backend.controller;

import com.tss.tssmanager_backend.dto.ContactoDTO;
import com.tss.tssmanager_backend.dto.EmpresaConContactoDTO;
import com.tss.tssmanager_backend.dto.EmpresaDTO;
import com.tss.tssmanager_backend.entity.Empresa;
import com.tss.tssmanager_backend.entity.Sector;
import com.tss.tssmanager_backend.entity.Usuario;
import com.tss.tssmanager_backend.enums.EstatusEmpresaEnum;
import com.tss.tssmanager_backend.exception.ResourceNotFoundException;
import com.tss.tssmanager_backend.repository.EmpresaRepository;
import com.tss.tssmanager_backend.service.EmpresaService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/empresas")
public class EmpresaController {

    private static final Logger logger = LoggerFactory.getLogger(EmpresaController.class);

    @Autowired
    private EmpresaService empresaService;
    @Autowired
    private EmpresaRepository empresaRepository;

    @PostMapping
    public ResponseEntity<?> agregarEmpresa(@RequestBody EmpresaDTO empresaDTO) {
        try {
            logger.debug("Solicitud para agregar empresa: {}", empresaDTO);
            Empresa empresa = convertToEntity(empresaDTO);
            EmpresaDTO nuevaEmpresaDTO = empresaService.agregarEmpresaConContactos(empresa, null);
            return ResponseEntity.ok(nuevaEmpresaDTO);
        } catch (IllegalArgumentException e) {
            logger.warn("Error de validación al agregar empresa: {}", e.getMessage());
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        } catch (SecurityException e) {
            logger.error("Usuario no autenticado: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Usuario no autenticado."));
        } catch (Exception e) {
            logger.error("Error interno al agregar empresa: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("message", "Ocurrió un error interno en el servidor."));
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> editarEmpresa(@PathVariable Integer id, @RequestBody EmpresaDTO empresaDTO) {
        try {
            logger.debug("Solicitud para editar empresa con ID: {}", id);
            Empresa empresa = convertToEntity(empresaDTO);
            EmpresaDTO empresaActualizadaDTO = empresaService.editarEmpresa(id, empresa);
            return ResponseEntity.ok(empresaActualizadaDTO);
        } catch (ResourceNotFoundException e) {
            logger.error("Empresa no encontrada con ID: {}", id, e);
            return ResponseEntity.notFound().build();
        } catch (IllegalArgumentException e) {
            logger.warn("Error de validación al editar empresa: {}", e.getMessage());
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        } catch (Exception e) {
            logger.error("Error interno al editar empresa: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("message", "Ocurrió un error interno en el servidor."));
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> eliminarEmpresa(@PathVariable Integer id) {
        try {
            logger.debug("Solicitud para eliminar empresa con ID: {}", id);
            empresaService.eliminarEmpresa(id);
            return ResponseEntity.noContent().build();
        } catch (ResourceNotFoundException e) {
            logger.error("Empresa no encontrada con ID: {}", id, e);
            return ResponseEntity.notFound().build();
        } catch (IllegalStateException e) {
            logger.error("Error al eliminar empresa: {}", e.getMessage(), e);
            return ResponseEntity.badRequest().build();
        } catch (Exception e) {
            logger.error("Error interno al eliminar empresa: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    @GetMapping
    public ResponseEntity<List<EmpresaDTO>> listarEmpresas(
            @RequestParam(required = false) String nombre,
            @RequestParam(required = false) String estatus) {
        try {
            logger.debug("Solicitud para listar empresas con nombre: {} y estatus: {}", nombre, estatus);
            List<EmpresaDTO> empresas = empresaService.listarEmpresas(nombre, estatus != null ? EstatusEmpresaEnum.valueOf(estatus) : null);
            return ResponseEntity.ok(empresas);
        } catch (IllegalArgumentException e) {
            logger.error("Parámetro inválido al listar empresas: {}", e.getMessage(), e);
            return ResponseEntity.badRequest().body(null);
        } catch (Exception e) {
            logger.error("Error interno al listar empresas: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(null);
        }
    }

    @PostMapping("/{empresaId}/contactos")
    public ResponseEntity<?> agregarContacto(@PathVariable Integer empresaId, @RequestBody ContactoDTO contactoDTO) {
        try {
            logger.debug("Solicitud para agregar contacto a empresa con ID: {}", empresaId);
            ContactoDTO nuevoContactoDTO = empresaService.agregarContacto(empresaId, contactoDTO);
            return ResponseEntity.ok(nuevoContactoDTO);

        } catch (IllegalArgumentException e) {
            logger.warn("Error de validación al agregar contacto: {}", e.getMessage());
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));

        } catch (ResourceNotFoundException e) {
            logger.error("Empresa no encontrada con ID: {}", empresaId, e);
            return ResponseEntity.notFound().build();
        } catch (SecurityException e) {
            logger.error("Usuario no autenticado: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        } catch (Exception e) {
            logger.error("Error interno al agregar contacto: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("message", "Ocurrió un error interno en el servidor."));
        }
    }

    @PutMapping("/contactos/{id}")
    public ResponseEntity<?> editarContacto(@PathVariable Integer id, @RequestBody ContactoDTO contactoDTO) {
        try {
            logger.debug("Solicitud para editar contacto con ID: {}", id);
            if (contactoDTO == null) {
                return ResponseEntity.badRequest().body(Map.of("message", "El cuerpo de la solicitud es nulo"));
            }
            ContactoDTO contactoActualizadoDTO = empresaService.editarContacto(id, contactoDTO);
            return ResponseEntity.ok(contactoActualizadoDTO);

        } catch (IllegalArgumentException e) {
            logger.warn("Error de validación al editar contacto: {}", e.getMessage());
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));

        } catch (ResourceNotFoundException e) {
            logger.error("Contacto no encontrado con ID: {}", id, e);
            return ResponseEntity.notFound().build();
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        } catch (Exception e) {
            logger.error("Error interno al editar contacto con ID {}: {}", id, e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("message", "Ocurrió un error interno en el servidor."));
        }
    }

    @DeleteMapping("/contactos/{id}")
    public ResponseEntity<Void> eliminarContacto(@PathVariable Integer id) {
        try {
            logger.debug("Solicitud para eliminar contacto con ID: {}", id);
            empresaService.eliminarContacto(id);
            return ResponseEntity.noContent().build();
        } catch (ResourceNotFoundException e) {
            logger.error("Contacto no encontrado con ID: {}", id, e);
            return ResponseEntity.notFound().build();
        } catch (IllegalStateException e) {
            logger.error("Error al eliminar contacto: {}", e.getMessage(), e);
            return ResponseEntity.badRequest().build();
        } catch (Exception e) {
            logger.error("Error interno al eliminar contacto: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    @GetMapping("/{empresaId}/contactos")
    public ResponseEntity<List<ContactoDTO>> listarContactosPorEmpresa(@PathVariable Integer empresaId) {
        try {
            logger.debug("Solicitud para listar contactos de empresa con ID: {}", empresaId);
            List<ContactoDTO> contactos = empresaService.listarContactosPorEmpresa(empresaId);
            return ResponseEntity.ok(contactos);
        } catch (Exception e) {
            logger.error("Error interno al listar contactos: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(null);
        }
    }

    private Empresa convertToEntity(EmpresaDTO empresaDTO) {
        Empresa empresa = new Empresa();
        empresa.setId(empresaDTO.getId());
        empresa.setNombre(empresaDTO.getNombre());
        empresa.setEstatus(empresaDTO.getEstatus());
        empresa.setSitioWeb(empresaDTO.getSitioWeb());
        if (empresaDTO.getSectorId() != null) {
            Sector sector = new Sector();
            sector.setId(empresaDTO.getSectorId());
            empresa.setSector(sector);
        }
        empresa.setDomicilioFisico(empresaDTO.getDomicilioFisico());
        empresa.setLatitud(empresaDTO.getLatitud());
        empresa.setLongitud(empresaDTO.getLongitud());
        empresa.setDomicilioFiscal(empresaDTO.getDomicilioFiscal());
        empresa.setRfc(empresaDTO.getRfc());
        empresa.setRazonSocial(empresaDTO.getRazonSocial());
        empresa.setRegimenFiscal(empresaDTO.getRegimenFiscal());


        if (empresaDTO.getPropietarioId() != null) {
            Usuario propietario = new Usuario();
            propietario.setId(empresaDTO.getPropietarioId());
            empresa.setPropietario(propietario);
        } else if (empresaDTO.getPropietario() != null && empresaDTO.getPropietario().getId() != null) {
            Usuario propietario = new Usuario();
            propietario.setId(empresaDTO.getPropietario().getId());
            empresa.setPropietario(propietario);
        }
        return empresa;
    }

    private Empresa convertToEntity(EmpresaConContactoDTO empresaConContactoDTO) {
        Empresa empresa = new Empresa();
        empresa.setId(empresaConContactoDTO.getId());
        empresa.setNombre(empresaConContactoDTO.getNombre());
        empresa.setEstatus(empresaConContactoDTO.getEstatus());
        empresa.setSitioWeb(empresaConContactoDTO.getSitioWeb());
        if (empresaConContactoDTO.getSectorId() != null) {
            Sector sector = new Sector();
            sector.setId(empresaConContactoDTO.getSectorId());
            empresa.setSector(sector);
        }
        empresa.setDomicilioFisico(empresaConContactoDTO.getDomicilioFisico());
        empresa.setDomicilioFiscal(empresaConContactoDTO.getDomicilioFiscal());
        empresa.setRfc(empresaConContactoDTO.getRfc());
        empresa.setRazonSocial(empresaConContactoDTO.getRazonSocial());
        empresa.setRegimenFiscal(empresaConContactoDTO.getRegimenFiscal());
        return empresa;
    }

    @GetMapping("/{id}/has-tratos")
    public ResponseEntity<Boolean> hasTratos(@PathVariable Integer id) {
        try {
            logger.debug("Solicitud para verificar si empresa con ID: {} tiene tratos", id);
            boolean hasTratos = empresaService.hasTratos(id);
            return ResponseEntity.ok(hasTratos);
        } catch (Exception e) {
            logger.error("Error al verificar tratos para empresa con ID: {}: {}", id, e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(false);
        }
    }

    @GetMapping("/con-equipos")
    public ResponseEntity<List<Empresa>> obtenerEmpresasConEquipos() {
        return ResponseEntity.ok(empresaService.obtenerEmpresasConEquipos());
    }

    @GetMapping("/{id}")
    public ResponseEntity<EmpresaDTO> getEmpresaById(@PathVariable Integer id) {
        try {
            logger.debug("Solicitud para obtener empresa con ID: {}", id);
            EmpresaDTO empresaDTO = empresaService.getEmpresaById(id);
            return ResponseEntity.ok(empresaDTO);
        } catch (ResourceNotFoundException e) {
            logger.error("Empresa no encontrada con ID: {}", id, e);
            return ResponseEntity.notFound().build();
        } catch (Exception e) {
            logger.error("Error interno al obtener empresa con ID: {}: {}", id, e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(null);
        }
    }

    @GetMapping("/contactos/{contactoId}")
    public ResponseEntity<ContactoDTO> getContactoById(@PathVariable Integer contactoId) {
        try {
            logger.debug("Solicitud para obtener contacto con ID: {}", contactoId);
            ContactoDTO contactoDTO = empresaService.getContactoById(contactoId);
            return ResponseEntity.ok(contactoDTO);
        } catch (ResourceNotFoundException e) {
            logger.error("Contacto no encontrado con ID: {}", contactoId, e);
            return ResponseEntity.notFound().build();
        } catch (Exception e) {
            logger.error("Error interno al obtener contacto con ID: {}: {}", contactoId, e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(null);
        }
    }

    @GetMapping("/sin-tratos")
    public ResponseEntity<List<Integer>> getEmpresasSinTratos() {
        List<Integer> empresasSinTratos = empresaService.getEmpresasSinTratos();
        return ResponseEntity.ok(empresasSinTratos);
    }

    @GetMapping("/contar-por-propietario")
    public ResponseEntity<List<Map<String, Object>>> contarEmpresasPorPropietario() {
        try {
            logger.debug("Solicitud para contar empresas por propietario");
            List<Object[]> resultados = empresaService.contarEmpresasPorPropietario();

            List<Map<String, Object>> response = resultados.stream()
                    .map(result -> {
                        Map<String, Object> map = new HashMap<>();
                        map.put("propietarioNombre", result[0]);
                        map.put("numeroUnidades", result[1]);
                        return map;
                    })
                    .collect(Collectors.toList());

            return ResponseEntity.ok(response);
        } catch (Exception e) {
            logger.error("Error al contar empresas por propietario: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(null);
        }
    }

    @GetMapping("/coordenadas/empresas")
    public ResponseEntity<List<EmpresaDTO>> getEmpresasConCoordenadas() {
        try {
            logger.debug("Solicitud para obtener empresas con coordenadas");
            List<EmpresaDTO> empresas = empresaService.getEmpresasConCoordenadas();
            return ResponseEntity.ok(empresas);
        } catch (Exception e) {
            logger.error("Error interno al obtener empresas con coordenadas: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(null);
        }
    }

    @GetMapping("/por-fases-trato")
    public ResponseEntity<List<EmpresaDTO>> listarEmpresasPorFasesTrato(
            @RequestParam List<String> fases) {
        try {
            List<Empresa> empresas = empresaRepository.findEmpresasConTratosEnFases(fases);

            List<EmpresaDTO> empresasDTO = empresas.stream()
                    .map(empresa -> empresaService.convertToEmpresaDTO(empresa))
                    .collect(Collectors.toList());

            return ResponseEntity.ok(empresasDTO);
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(null);
        }
    }

    @GetMapping("/clientes")
    public ResponseEntity<List<EmpresaDTO>> obtenerEmpresas() {
        try {
            List<EmpresaDTO> empresasDTO = empresaService.obtenerEmpresasClientes();
            return ResponseEntity.ok(empresasDTO);
        } catch (Exception e) {
            logger.error("Error: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(null);
        }
    }
}