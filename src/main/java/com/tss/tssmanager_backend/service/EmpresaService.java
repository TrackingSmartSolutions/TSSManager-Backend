package com.tss.tssmanager_backend.service;

import com.tss.tssmanager_backend.dto.ContactoDTO;
import com.tss.tssmanager_backend.dto.EmpresaDTO;
import com.tss.tssmanager_backend.dto.CorreoDTO;
import com.tss.tssmanager_backend.dto.PropietarioDTO;
import com.tss.tssmanager_backend.dto.TelefonoDTO;
import com.tss.tssmanager_backend.entity.*;
import com.tss.tssmanager_backend.enums.*;
import org.springframework.context.annotation.Lazy;
import com.tss.tssmanager_backend.exception.ResourceNotFoundException;
import com.tss.tssmanager_backend.repository.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class EmpresaService {

    private static final Logger logger = LoggerFactory.getLogger(EmpresaService.class);

    @Autowired
    private EmpresaRepository empresaRepository;

    @Autowired
    private ContactoRepository contactoRepository;

    @Autowired
    private CorreoContactoRepository correoContactoRepository;

    @Autowired
    private TelefonoContactoRepository telefonoContactoRepository;

    @Autowired
    private UsuarioRepository usuarioRepository;

    @Autowired
    private FacturaRepository facturaRepository;

    @Autowired
    private TratoRepository tratoRepository;

    @Autowired
    private SectorRepository sectorRepository;

    @Autowired
    private SolicitudFacturaNotaRepository solicitudRepository;

    @Autowired
    @Lazy
    private CotizacionService cotizacionService;

    @Cacheable(value = "empresas", key = "#id")
    public Empresa findById(Integer id) {
        return empresaRepository.findById(id).orElse(null);
    }

    @Cacheable(value = "empresas", key = "'propietario_' + #propietarioId")
    public List<Empresa> findByPropietarioId(Integer propietarioId) {
        return empresaRepository.findByPropietario_Id(propietarioId);
    }

    @Cacheable(value = "empresas", key = "'estatus_' + #estatus")
    public List<Empresa> findByEstatus(EstatusEmpresaEnum estatus) {
        return empresaRepository.findByEstatus(estatus);
    }

    @CacheEvict(value = "empresas", key = "#empresa.id")
    public Empresa save(Empresa empresa) {
        return empresaRepository.save(empresa);
    }

    @CacheEvict(value = "empresas", allEntries = true)
    public void clearCache() {
        // Método para limpiar todo el cache de empresas
    }

    @Cacheable(value = "contactos", key = "'empresa_' + #empresaId")
    public List<Contacto> findByEmpresaId(Integer empresaId) {
        return contactoRepository.findByEmpresaId(empresaId);
    }

    @CacheEvict(value = "contactos", key = "#contacto.id")
    public Contacto save(Contacto contacto) {
        return contactoRepository.save(contacto);
    }

    @Transactional
    public EmpresaDTO agregarEmpresaConContactos(Empresa empresa, List<ContactoDTO> contactosDTO) {
        logger.info("Agregando nueva empresa con contactos: {}", empresa.getNombre());
        Usuario usuarioLogueado = getUsuarioLogueado();
        if (usuarioLogueado == null) {
            logger.error("Usuario no autenticado al intentar agregar empresa");
            throw new SecurityException("Usuario no autenticado");
        }

        empresa.setPropietario(usuarioLogueado);
        empresa.setCreadoPor(usuarioLogueado.getNombreUsuario());
        empresa.setModificadoPor(usuarioLogueado.getNombreUsuario());
        empresa.setFechaCreacion(Instant.now());
        empresa.setFechaModificacion(Instant.now());
        empresa.setFechaUltimaActividad(Instant.now());

        validateEmpresa(empresa);

        Empresa savedEmpresa = empresaRepository.save(empresa);

        if (contactosDTO != null && !contactosDTO.isEmpty()) {
            for (ContactoDTO contactoDTO : contactosDTO) {

                boolean tieneCorreo = contactoDTO.getCorreos() != null && contactoDTO.getCorreos().stream()
                        .anyMatch(c -> c.getCorreo() != null && !c.getCorreo().trim().isEmpty());

                boolean tieneTelefono = contactoDTO.getTelefonos() != null && contactoDTO.getTelefonos().stream()
                        .anyMatch(t -> t.getTelefono() != null && !t.getTelefono().trim().isEmpty());

                if (!tieneCorreo && !tieneTelefono) {
                    throw new IllegalArgumentException("El contacto " + contactoDTO.getNombre() + " debe tener al menos un teléfono o un correo electrónico.");
                }

                Contacto contacto = new Contacto();
                contacto.setEmpresa(savedEmpresa);
                contacto.setPropietario(savedEmpresa.getPropietario());
                contacto.setCreadoPor(usuarioLogueado.getNombreUsuario());
                contacto.setModificadoPor(usuarioLogueado.getNombreUsuario());
                contacto.setNombre(contactoDTO.getNombre());
                contacto.setRol(contactoDTO.getRol());
                contacto.setCelular(contactoDTO.getCelular());
                contacto.setFechaCreacion(Instant.now());
                contacto.setFechaModificacion(Instant.now());
                contacto.setFechaUltimaActividad(Instant.now());

                if (contacto.getNombre() == null || contacto.getNombre().trim().isEmpty()) {
                    contacto.setNombre("Contacto de " + (contacto.getRol() != null ? contacto.getRol().name() : RolContactoEnum.RECEPCION.name()));
                }

                if (contactoDTO.getCorreos() != null) {
                    List<CorreoContacto> correos = contactoDTO.getCorreos().stream()
                            .map(dto -> {
                                if (dto.getCorreo() == null || dto.getCorreo().trim().isEmpty()) {
                                    return null;
                                }
                                CorreoContacto correo = new CorreoContacto();
                                correo.setCorreo(dto.getCorreo());
                                correo.setContacto(contacto);
                                return correo;
                            })
                            .filter(java.util.Objects::nonNull)
                            .collect(Collectors.toList());
                    contacto.setCorreos(correos);
                }

                if (contactoDTO.getTelefonos() != null) {
                    List<TelefonoContacto> telefonos = contactoDTO.getTelefonos().stream()
                            .map(dto -> {
                                if (dto.getTelefono() == null || dto.getTelefono().trim().isEmpty()) {
                                    return null;
                                }
                                TelefonoContacto telefono = new TelefonoContacto();
                                telefono.setTelefono(dto.getTelefono());
                                telefono.setContacto(contacto);
                                return telefono;
                            })
                            .filter(java.util.Objects::nonNull)
                            .collect(Collectors.toList());
                    contacto.setTelefonos(telefonos);
                }

                contactoRepository.save(contacto);
            }
        }

        logger.info("Empresa con contactos agregada exitosamente con ID: {}", savedEmpresa.getId());
        return convertToEmpresaDTO(savedEmpresa);
    }

    @Transactional
    public EmpresaDTO editarEmpresa(Integer id, Empresa empresaActualizada) {
        logger.info("Editando empresa con ID: {}", id);
        Empresa empresa = empresaRepository.findById(id)
                .orElseThrow(() -> {
                    logger.error("Empresa no encontrada con ID: {}", id);
                    return new ResourceNotFoundException("Empresa no encontrada con id: " + id);
                });

        empresa.setNombre(empresaActualizada.getNombre());
        empresa.setEstatus(empresaActualizada.getEstatus());
        empresa.setSitioWeb(empresaActualizada.getSitioWeb());
        empresa.setDomicilioFisico(empresaActualizada.getDomicilioFisico());
        empresa.setLatitud(empresaActualizada.getLatitud());
        empresa.setLongitud(empresaActualizada.getLongitud());
        empresa.setDomicilioFiscal(empresaActualizada.getDomicilioFiscal());
        empresa.setRfc(empresaActualizada.getRfc());
        empresa.setRazonSocial(empresaActualizada.getRazonSocial());
        empresa.setRegimenFiscal(empresaActualizada.getRegimenFiscal());
        if (empresaActualizada.getSector() != null && empresaActualizada.getSector().getId() != null) {
            Sector sector = sectorRepository.findById(empresaActualizada.getSector().getId())
                    .orElseThrow(() -> new ResourceNotFoundException("Sector no encontrado con id: " + empresaActualizada.getSector().getId()));
            empresa.setSector(sector);
        } else if (empresaActualizada.getSector() == null) {
            empresa.setSector(null);
        }
        empresa.setFechaModificacion(Instant.now());
        empresa.setFechaUltimaActividad(Instant.now());

        if (empresaActualizada.getPropietario() != null && empresaActualizada.getPropietario().getId() != null) {
            Usuario propietario = usuarioRepository.findById(empresaActualizada.getPropietario().getId())
                    .orElseThrow(() -> new ResourceNotFoundException("Usuario no encontrado con id: " + empresaActualizada.getPropietario().getId()));
            empresa.setPropietario(propietario);

            List<Contacto> contactos = contactoRepository.findByEmpresaId(id);
            for (Contacto contacto : contactos) {
                contacto.setPropietario(propietario);
                contacto.setFechaModificacion(Instant.now());
                contacto.setFechaUltimaActividad(Instant.now());
                contactoRepository.save(contacto);
            }
        } else if (empresaActualizada.getPropietario() != null && empresaActualizada.getPropietario().getId() == null) {
            logger.warn("Propietario con ID nulo ignorado al editar empresa con ID: {}", id);
        }

        String usuarioLogueado = getUsuarioLogueadoName();
        if (usuarioLogueado != null) {
            empresa.setModificadoPor(usuarioLogueado);
        } else {
            logger.warn("Usuario logueado no encontrado, usando propietario como modificadoPor");
            empresa.setModificadoPor(empresa.getCreadoPor());
        }

        validateEmpresa(empresa);
        Empresa savedEmpresa = empresaRepository.save(empresa);
        recalcularSolicitudesPorCambioFiscal(savedEmpresa);
        logger.info("Empresa con ID: {} editada exitosamente", id);
        return convertToEmpresaDTO(savedEmpresa);
    }

    private void recalcularSolicitudesPorCambioFiscal(Empresa cliente) {
        try {
            List<SolicitudFacturaNota> solicitudes = solicitudRepository.findByClienteId(cliente.getId());

            if (solicitudes == null || solicitudes.isEmpty()) {
                return;
            }

            logger.info("Recalculando impuestos para {} solicitudes del cliente {}", solicitudes.size(), cliente.getNombre());

            for (SolicitudFacturaNota solicitud : solicitudes) {

                boolean cuentaPagada = solicitud.getCuentaPorCobrar() != null
                        && solicitud.getCuentaPorCobrar().getEstatus() == EstatusPagoEnum.PAGADO;

                boolean yaTimbrada = facturaRepository.findByNoSolicitud(solicitud.getIdentificador()).isPresent();

                if (cuentaPagada || yaTimbrada) {
                    logger.info("Saltando recálculo para solicitud {} porque está pagada o timbrada.", solicitud.getIdentificador());
                    continue;
                }

                BigDecimal subtotal = solicitud.getSubtotal();

                BigDecimal iva = subtotal.multiply(new BigDecimal("0.16"));
                solicitud.setIva(iva);

                BigDecimal isrEstatal = BigDecimal.ZERO;
                BigDecimal isrFederal = BigDecimal.ZERO;

                if (solicitud.getTipo() == TipoDocumentoSolicitudEnum.SOLICITUD_DE_FACTURA &&
                        (cliente.getRegimenFiscal().equals("601") ||
                                cliente.getRegimenFiscal().equals("627"))) {

                    String domicilioFiscal = cliente.getDomicilioFiscal() != null ? cliente.getDomicilioFiscal().toLowerCase() : "";
                    boolean hasGuanajuato = domicilioFiscal.contains("gto") || domicilioFiscal.contains("guanajuato");
                    boolean cpMatch = domicilioFiscal.matches(".*\\b(36|37|38)\\d{4}\\b.*");

                    isrFederal = subtotal.multiply(new BigDecimal("0.0125"));

                    if (cpMatch || hasGuanajuato) {
                        isrEstatal = subtotal.multiply(new BigDecimal("0.02"));
                    }
                }

                BigDecimal total = subtotal.add(iva).subtract(isrEstatal).subtract(isrFederal);

                solicitud.setTotal(total);

                try {
                    solicitud.setImporteLetra(cotizacionService.convertToLetter(total));
                } catch (Exception e) {
                    logger.error("Error al convertir numero a letra en recálculo: {}", e.getMessage());
                }

                solicitud.setFechaModificacion(LocalDateTime.now());
            }

            solicitudRepository.saveAll(solicitudes);

        } catch (Exception e) {
            logger.error("Error al recalcular solicitudes vinculadas: {}", e.getMessage());
        }
    }

    @Transactional
    public void eliminarEmpresa(Integer id) {
        logger.info("Eliminando empresa con ID: {}", id);
        Empresa empresa = empresaRepository.findById(id)
                .orElseThrow(() -> {
                    logger.error("Empresa no encontrada con ID: {}", id);
                    return new ResourceNotFoundException("Empresa no encontrada con id: " + id);
                });
        if (contactoRepository.countByEmpresaId(id) > 0) {
            logger.error("No se puede eliminar la empresa con ID: {} porque tiene contactos asociados", id);
            throw new IllegalStateException("No se puede eliminar una empresa con contactos asociados");
        }
        empresaRepository.delete(empresa);
        logger.info("Empresa con ID: {} eliminada exitosamente", id);
    }

    public List<EmpresaDTO> listarEmpresas(String nombre, EstatusEmpresaEnum estatus) {
        logger.info("Listando empresas con nombre: {} y estatus: {}", nombre, estatus);
        List<Empresa> empresas;
        if (nombre != null && !nombre.trim().isEmpty() && estatus != null) {
            empresas = empresaRepository.findByNombreContainingIgnoreCaseAndEstatus(nombre, estatus);
        } else if (estatus != null) {
            empresas = empresaRepository.findByEstatus(estatus);
        } else if (nombre != null && !nombre.trim().isEmpty()) {
            empresas = empresaRepository.findByNombreContainingIgnoreCase(nombre);
        } else {
            empresas = empresaRepository.findAll();
        }
        List<EmpresaDTO> result = empresas.stream().map(this::convertToEmpresaDTO).collect(Collectors.toList());
        logger.info("Se encontraron {} empresas", result.size());
        return result;
    }

    @Transactional
    public ContactoDTO agregarContacto(Integer empresaId, ContactoDTO contactoDTO) {
        logger.info("Agregando contacto para empresa con ID: {}", empresaId);
        Empresa empresa = empresaRepository.findById(empresaId)
                .orElseThrow(() -> {
                    logger.error("Empresa no encontrada con ID: {}", empresaId);
                    return new ResourceNotFoundException("Empresa no encontrada con id: " + empresaId);
                });
        String usuarioLogueado = getUsuarioLogueadoName();
        if (usuarioLogueado == null) {
            logger.error("Usuario no autenticado al intentar agregar contacto");
            throw new SecurityException("Usuario no autenticado");
        }

        boolean tieneCorreo = contactoDTO.getCorreos() != null && contactoDTO.getCorreos().stream()
                .anyMatch(c -> c.getCorreo() != null && !c.getCorreo().trim().isEmpty());

        boolean tieneTelefono = contactoDTO.getTelefonos() != null && contactoDTO.getTelefonos().stream()
                .anyMatch(t -> t.getTelefono() != null && !t.getTelefono().trim().isEmpty());

        if (!tieneCorreo && !tieneTelefono) {
            throw new IllegalArgumentException("Debe proporcionar al menos un teléfono o un correo electrónico.");
        }

        validarDuplicados(empresaId, contactoDTO, null);

        Contacto contacto = new Contacto();
        contacto.setEmpresa(empresa);
        contacto.setPropietario(empresa.getPropietario());
        contacto.setCreadoPor(usuarioLogueado);
        contacto.setModificadoPor(usuarioLogueado);
        contacto.setNombre(contactoDTO.getNombre());
        contacto.setRol(contactoDTO.getRol());
        contacto.setCelular(contactoDTO.getCelular());
        contacto.setFechaCreacion(Instant.now());
        contacto.setFechaModificacion(Instant.now());
        contacto.setFechaUltimaActividad(Instant.now());

        if (contacto.getNombre() == null || contacto.getNombre().trim().isEmpty()) {
            contacto.setNombre("Contacto de " + (contacto.getRol() != null ? contacto.getRol().name() : RolContactoEnum.RECEPCION.name()));
        }

        if (contactoDTO.getCorreos() != null) {
            List<CorreoContacto> correos = contactoDTO.getCorreos().stream()
                    .map(dto -> {
                        if (dto.getCorreo() == null || dto.getCorreo().trim().isEmpty()) {
                            throw new IllegalArgumentException("El correo no puede estar vacío");
                        }
                        CorreoContacto correo = new CorreoContacto();
                        correo.setCorreo(dto.getCorreo());
                        correo.setContacto(contacto);
                        return correo;
                    })
                    .collect(Collectors.toList());
            contacto.setCorreos(correos);
        }

        if (contactoDTO.getTelefonos() != null) {
            List<TelefonoContacto> telefonos = contactoDTO.getTelefonos().stream()
                    .map(dto -> {
                        if (dto.getTelefono() == null || dto.getTelefono().trim().isEmpty()) {
                            throw new IllegalArgumentException("El teléfono no puede estar vacío");
                        }
                        TelefonoContacto telefono = new TelefonoContacto();
                        telefono.setTelefono(dto.getTelefono());
                        telefono.setContacto(contacto);
                        return telefono;
                    })
                    .collect(Collectors.toList());
            contacto.setTelefonos(telefonos);
        }

        Contacto savedContacto = contactoRepository.save(contacto);

        empresa.setFechaUltimaActividad(Instant.now());
        empresaRepository.save(empresa);
        logger.info("Contacto agregado exitosamente con ID: {}", savedContacto.getId());
        return convertToContactoDTO(savedContacto);
    }

    @Transactional
    public ContactoDTO editarContacto(Integer id, ContactoDTO contactoDTO) {
        logger.info("Editando contacto con ID: {}", id);

        try {
            Contacto contacto = contactoRepository.findById(id)
                    .orElseThrow(() -> {
                        logger.error("Contacto no encontrado con ID: {}", id);
                        return new ResourceNotFoundException("Contacto no encontrado con id: " + id);
                    });
            boolean tieneCorreo = contactoDTO.getCorreos() != null && contactoDTO.getCorreos().stream()
                    .anyMatch(c -> c.getCorreo() != null && !c.getCorreo().trim().isEmpty());

            boolean tieneTelefono = contactoDTO.getTelefonos() != null && contactoDTO.getTelefonos().stream()
                    .anyMatch(t -> t.getTelefono() != null && !t.getTelefono().trim().isEmpty());

            if (!tieneCorreo && !tieneTelefono) {
                throw new IllegalArgumentException("Debe proporcionar al menos un teléfono o un correo electrónico.");
            }

            validarDuplicados(contacto.getEmpresa().getId(), contactoDTO, id);
            // Actualizar campos básicos
            contacto.setNombre(contactoDTO.getNombre());
            contacto.setRol(contactoDTO.getRol());
            contacto.setCelular(contactoDTO.getCelular());

            // Validar nombre
            if (contacto.getNombre() == null || contacto.getNombre().trim().isEmpty()) {
                contacto.setNombre("Contacto de " + (contacto.getRol() != null ? contacto.getRol().name() : RolContactoEnum.RECEPCION.name()));
            }

            contacto.setFechaModificacion(Instant.now());
            contacto.setFechaUltimaActividad(Instant.now());

            // Mantener propietario de la empresa
            Empresa empresa = contacto.getEmpresa();
            if (empresa != null && empresa.getPropietario() != null) {
                contacto.setPropietario(empresa.getPropietario());
            }

            // Determinar usuario modificador
            String usuarioLogueado = getUsuarioLogueadoName();
            if (usuarioLogueado != null) {
                contacto.setModificadoPor(usuarioLogueado);
            } else if (contactoDTO.getModificadoPor() != null && !contactoDTO.getModificadoPor().trim().isEmpty()) {
                contacto.setModificadoPor(contactoDTO.getModificadoPor());
            } else {
                contacto.setModificadoPor(contacto.getCreadoPor());
            }

            // Eliminar correos existentes usando repositorio
            if (contactoDTO.getCorreos() != null) {
                correoContactoRepository.deleteByContactoId(id);
                correoContactoRepository.flush();

                // Crear nuevos correos
                for (CorreoDTO correoDTO : contactoDTO.getCorreos()) {
                    if (correoDTO.getCorreo() != null && !correoDTO.getCorreo().trim().isEmpty()) {
                        CorreoContacto correo = new CorreoContacto();
                        correo.setCorreo(correoDTO.getCorreo().trim());
                        correo.setContacto(contacto);
                        correoContactoRepository.save(correo);
                    }
                }
            }

            // Eliminar teléfonos existentes usando repositorio
            if (contactoDTO.getTelefonos() != null) {
                telefonoContactoRepository.deleteByContactoId(id);
                telefonoContactoRepository.flush();

                // Crear nuevos teléfonos
                for (TelefonoDTO telefonoDTO : contactoDTO.getTelefonos()) {
                    if (telefonoDTO.getTelefono() != null && !telefonoDTO.getTelefono().trim().isEmpty()) {
                        TelefonoContacto telefono = new TelefonoContacto();
                        telefono.setTelefono(telefonoDTO.getTelefono().trim());
                        telefono.setContacto(contacto);
                        telefonoContactoRepository.save(telefono);
                    }
                }
            }

            // Guardar el contacto
            Contacto savedContacto = contactoRepository.save(contacto);

            // Actualizar fecha de última actividad de la empresa
            empresa.setFechaUltimaActividad(Instant.now());
            empresaRepository.save(empresa);

            logger.info("Contacto con ID: {} editado exitosamente", id);
            return convertToContactoDTO(savedContacto);

        } catch (ResourceNotFoundException e) {
            throw e;
        } catch (Exception e) {
            logger.error("Error inesperado al editar contacto con ID {}: {}", id, e.getMessage(), e);
            throw new RuntimeException("Error al editar contacto: " + e.getMessage(), e);
        }
    }

    @Transactional
    public void eliminarContacto(Integer id) {
        logger.info("Eliminando contacto con ID: {}", id);
        Contacto contacto = contactoRepository.findById(id)
                .orElseThrow(() -> {
                    logger.error("Contacto no encontrado con ID: {}", id);
                    return new ResourceNotFoundException("Contacto no encontrado con id: " + id);
                });
        Empresa empresa = contacto.getEmpresa();
        if (contactoRepository.countByEmpresaId(empresa.getId()) <= 1) {
            logger.error("No se puede eliminar el último contacto de la empresa con ID: {}", empresa.getId());
            throw new IllegalStateException("No se puede eliminar el último contacto de la empresa");
        }
        contactoRepository.delete(contacto);
        empresa.setFechaUltimaActividad(Instant.now());
        empresaRepository.save(empresa);
        logger.info("Contacto con ID: {} eliminado exitosamente", id);
    }

    @Transactional(readOnly = true)
    public List<ContactoDTO> listarContactosPorEmpresa(Integer empresaId) {
        logger.info("Listando contactos para empresa con ID: {}", empresaId);
        List<Contacto> contactos = contactoRepository.findByEmpresaId(empresaId);
        List<ContactoDTO> result = contactos.stream().map(this::convertToContactoDTO).collect(Collectors.toList());
        logger.info("Se encontraron {} contactos para la empresa con ID: {}", result.size(), empresaId);
        return result;
    }

    @Transactional(readOnly = true)
    public ContactoDTO getContactoById(Integer id) {
        logger.info("Obteniendo contacto con ID: {}", id);
        Contacto contacto = contactoRepository.findById(id)
                .orElseThrow(() -> {
                    logger.error("Contacto no encontrado con ID: {}", id);
                    return new ResourceNotFoundException("Contacto no encontrado con id: " + id);
                });
        return convertToContactoDTO(contacto);
    }

    public EmpresaDTO convertToEmpresaDTO(Empresa empresa) {
        EmpresaDTO dto = new EmpresaDTO();
        dto.setId(empresa.getId());
        dto.setNombre(empresa.getNombre());
        dto.setEstatus(empresa.getEstatus());
        dto.setSitioWeb(empresa.getSitioWeb());
        if (empresa.getSector() != null) {
            dto.setSectorId(empresa.getSector().getId());
            dto.setSectorNombre(empresa.getSector().getNombreSector());
        }
        dto.setDomicilioFisico(empresa.getDomicilioFisico());
        dto.setDomicilioFiscal(empresa.getDomicilioFiscal());
        dto.setRfc(empresa.getRfc());
        dto.setRazonSocial(empresa.getRazonSocial());
        dto.setRegimenFiscal(empresa.getRegimenFiscal());
        dto.setFechaCreacion(empresa.getFechaCreacion());
        dto.setFechaModificacion(empresa.getFechaModificacion());
        dto.setFechaUltimaActividad(empresa.getFechaUltimaActividad());
        if (empresa.getPropietario() != null) {
            PropietarioDTO propietarioDTO = new PropietarioDTO();
            propietarioDTO.setId(empresa.getPropietario().getId());
            propietarioDTO.setNombreUsuario(empresa.getPropietario().getNombreUsuario());
            dto.setPropietario(propietarioDTO);
        }
        dto.setLatitud(empresa.getLatitud());
        dto.setLongitud(empresa.getLongitud());
        String datoOriginal = empresa.getCreadoPor();
        String nombreParaMostrar = "Desconocido";

        if (datoOriginal != null) {
            Usuario usuarioEncontrado = null;

            if (datoOriginal.matches("\\d+")) {
                try {
                    Integer idUsuario = Integer.parseInt(datoOriginal);
                    usuarioEncontrado = usuarioRepository.findById(idUsuario).orElse(null);
                } catch (NumberFormatException e) {
                }
            }
            else {
                usuarioEncontrado = usuarioRepository.findByNombreUsuario(datoOriginal);
            }

            if (usuarioEncontrado != null) {
                nombreParaMostrar = usuarioEncontrado.getNombre();
            } else {
                nombreParaMostrar = datoOriginal;
            }
        }

        dto.setCreadoPor(nombreParaMostrar);
        return dto;
    }


    private ContactoDTO convertToContactoDTO(Contacto contacto) {
        ContactoDTO dto = new ContactoDTO();
        dto.setId(contacto.getId());
        dto.setNombre(contacto.getNombre());
        dto.setRol(contacto.getRol());
        dto.setCelular(contacto.getCelular());
        dto.setFechaCreacion(contacto.getFechaCreacion());
        dto.setFechaModificacion(contacto.getFechaModificacion());
        dto.setFechaUltimaActividad(contacto.getFechaUltimaActividad());
        dto.setEmpresaId(contacto.getEmpresa().getId());
        dto.setCorreos(contacto.getCorreos().stream()
                .map(correo -> {
                    CorreoDTO correoDTO = new CorreoDTO();
                    correoDTO.setCorreo(correo.getCorreo());
                    return correoDTO;
                })
                .collect(Collectors.toList()));
        dto.setTelefonos(contacto.getTelefonos().stream()
                .map(telefono -> {
                    TelefonoDTO telefonoDTO = new TelefonoDTO();
                    telefonoDTO.setTelefono(telefono.getTelefono());
                    return telefonoDTO;
                })
                .collect(Collectors.toList()));
        dto.setCreadoPor(contacto.getCreadoPor());
        dto.setModificadoPor(contacto.getModificadoPor());
        if (contacto.getPropietario() != null) {
            PropietarioDTO propietarioDTO = new PropietarioDTO();
            propietarioDTO.setId(contacto.getPropietario().getId());
            propietarioDTO.setNombreUsuario(contacto.getPropietario().getNombreUsuario());
            dto.setPropietario(propietarioDTO);
        }
        return dto;
    }

    private void validateEmpresa(Empresa empresa) {
        if (empresa.getNombre() == null || empresa.getNombre().trim().isEmpty()) {
            logger.error("Validación fallida: Nombre es obligatorio para empresa");
            throw new IllegalArgumentException("Nombre es obligatorio");
        }

        String nombre = empresa.getNombre().trim();
        long repetidas = empresaRepository.countByNombre(nombre, empresa.getId());
        if (repetidas > 0) {
            logger.warn("Intento de registrar empresa duplicada: {}", nombre);
            throw new IllegalArgumentException(
                    "Ya existe una empresa registrada con el nombre \"" + nombre + "\".");
        }
    }

    private String getUsuarioLogueadoName() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth.getName() == null) {
            logger.warn("No se encontró usuario autenticado en el contexto de seguridad");
            return null;
        }
        logger.debug("Usuario autenticado: {}", auth.getName());
        return auth.getName();
    }

    private Usuario getUsuarioLogueado() {
        String nombreUsuario = getUsuarioLogueadoName();
        return nombreUsuario != null ? usuarioRepository.findByNombreUsuario(nombreUsuario) : null;
    }

    @Transactional(readOnly = true)
    public boolean hasTratos(Integer empresaId) {
        logger.info("Checking if empresa with ID: {} has tratos", empresaId);
        return tratoRepository.existsByEmpresaId(empresaId);
    }

    @Transactional(readOnly = true)
    public EmpresaDTO getEmpresaById(Integer id) {
        logger.info("Obteniendo empresa con ID: {}", id);
        Empresa empresa = empresaRepository.findById(id)
                .orElseThrow(() -> {
                    logger.error("Empresa no encontrada con ID: {}", id);
                    return new ResourceNotFoundException("Empresa no encontrada con id: " + id);
                });
        return convertToEmpresaDTO(empresa);
    }

    @Transactional(readOnly = true)
    public List<Integer> getEmpresasSinTratos() {
        logger.info("Obteniendo empresas sin tratos");
        return empresaRepository.findEmpresasSinTratos();
    }

    @Transactional(readOnly = true)
    public List<Object[]> contarEmpresasPorPropietario() {
        logger.info("Contando empresas por propietario");
        return empresaRepository.contarEmpresasPorPropietario();
    }

    @Transactional(readOnly = true)
    public List<EmpresaDTO> getEmpresasConCoordenadas() {
        logger.info("Obteniendo empresas con coordenadas");
        List<Empresa> empresas = empresaRepository.findAll();
        List<EmpresaDTO> result = empresas.stream()
                .map(this::convertToEmpresaDTO)
                .collect(Collectors.toList());
        logger.info("Se encontraron {} empresas", result.size());
        return result;
    }

    public List<Empresa> obtenerEmpresasConEquipos() {
        return empresaRepository.findEmpresasConEquipos();
    }

    private void validarDuplicados(Integer empresaId, ContactoDTO dto, Integer excludeId) {

        String nombre = dto.getNombre() != null ? dto.getNombre().trim() : "";
        if (!nombre.isEmpty()
                && contactoRepository.countByNombreEnEmpresa(empresaId, nombre, excludeId) > 0) {
            throw new IllegalArgumentException(
                    "Ya existe un contacto con el nombre \"" + nombre + "\" en esta empresa.");
        }

        List<String> correosRaw = dto.getCorreos() == null
                ? new ArrayList<String>()
                : dto.getCorreos().stream()
                .map(CorreoDTO::getCorreo)
                .filter(Objects::nonNull)
                .map(s -> s.trim().toLowerCase())
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toList());

        Set<String> correos = new LinkedHashSet<>(correosRaw);
        if (correos.size() < correosRaw.size()) {
            throw new IllegalArgumentException(
                    "El contacto tiene correos repetidos entre sí. Elimina los duplicados.");
        }

        if (!correos.isEmpty()) {
            List<Contacto> conflictos =
                    contactoRepository.findByCorreosIn(new ArrayList<>(correos), excludeId);
            if (!conflictos.isEmpty()) {
                Contacto c = conflictos.get(0);
                String correoDuplicado = c.getCorreos().stream()
                        .map(cor -> cor.getCorreo().trim().toLowerCase())
                        .filter(correos::contains)
                        .findFirst()
                        .orElse("");
                throw new IllegalArgumentException(
                        "El correo \"" + correoDuplicado + "\" ya está registrado en el contacto \""
                                + c.getNombre() + "\" de la empresa \"" + c.getEmpresa().getNombre() + "\".");
            }
        }

        List<String> telefonosRaw = dto.getTelefonos() == null
                ? new ArrayList<String>()
                : dto.getTelefonos().stream()
                .map(TelefonoDTO::getTelefono)
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toList());

        Set<String> numeros = new LinkedHashSet<>(telefonosRaw);
        if (numeros.size() < telefonosRaw.size()) {
            throw new IllegalArgumentException(
                    "El contacto tiene teléfonos repetidos entre sí. Elimina los duplicados.");
        }

        String celular = dto.getCelular() != null ? dto.getCelular().trim() : "";
        if (!celular.isEmpty()) {
            numeros.add(celular);
        }

        if (!numeros.isEmpty()) {
            List<Contacto> conflictos =
                    contactoRepository.findByNumerosIn(new ArrayList<>(numeros), excludeId);
            if (!conflictos.isEmpty()) {
                Contacto c = conflictos.get(0);
                String numeroDuplicado = c.getTelefonos().stream()
                        .map(tel -> tel.getTelefono().trim())
                        .filter(numeros::contains)
                        .findFirst()
                        .orElseGet(() -> {
                            String cel = c.getCelular() != null ? c.getCelular().trim() : "";
                            return numeros.contains(cel) ? cel : "";
                        });
                throw new IllegalArgumentException(
                        "El número \"" + numeroDuplicado + "\" ya está registrado (como teléfono o celular) en el contacto \""
                                + c.getNombre() + "\" de la empresa \"" + c.getEmpresa().getNombre() + "\".");
            }
        }
    }

    @Transactional(readOnly = true)
    public List<EmpresaDTO> obtenerEmpresasClientes() {
        List<Empresa> empresas = empresaRepository.findAllClientes();
        return empresas.stream()
                .map(this::convertToEmpresaDTO)
                .collect(Collectors.toList());
    }
}