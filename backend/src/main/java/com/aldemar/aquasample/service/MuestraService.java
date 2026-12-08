package com.aldemar.aquasample.service;

import com.aldemar.aquasample.dto.CambioEstadoDto;
import com.aldemar.aquasample.dto.MuestraDto;
import com.aldemar.aquasample.dto.MuestraMapper;
import com.aldemar.aquasample.exception.AccionNoPermitidaException;
import com.aldemar.aquasample.exception.CodigoAmbiguoException;
import com.aldemar.aquasample.exception.IdNoCoincideException;
import com.aldemar.aquasample.exception.MuestraDuplicadaException;
import com.aldemar.aquasample.exception.MuestraNoEncontradaException;
import com.aldemar.aquasample.exception.MuestraYaValidadaException;
import com.aldemar.aquasample.exception.ValidacionCampoException;
import com.aldemar.aquasample.model.EstadoRevision;
import com.aldemar.aquasample.model.Muestra;
import com.aldemar.aquasample.model.Rol;
import com.aldemar.aquasample.model.Usuario;
import com.aldemar.aquasample.repository.MuestraRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Lógica de negocio de las muestras. El Controller solo recibe y responde;
 * aquí se decide qué hacer (crear, actualizar, rechazar duplicados...).
 */
@Service
public class MuestraService {

    /** Estados que un OPERARIO puede dejar en una muestra al crearla o sincronizarla. */
    private static final Set<EstadoRevision> ESTADOS_OPERARIO = Set.of(EstadoRevision.BORRADOR, EstadoRevision.ENVIADA);

    private final MuestraRepository repository;
    private final UsuarioService usuarioService;

    // Spring entrega las dependencias por el constructor (inyección de dependencias).
    public MuestraService(MuestraRepository repository, UsuarioService usuarioService) {
        this.repository = repository;
        this.usuarioService = usuarioService;
    }

    /** Resultado de un upsert: la muestra guardada y si se creó (true) o se actualizó (false). */
    public record ResultadoUpsert(MuestraDto muestra, boolean creada) {
    }

    @Transactional(readOnly = true)
    public List<MuestraDto> listar(String centro, String tren, String linea, EstadoRevision estado,
                                   LocalDate desde, LocalDate hasta) {
        // "desde" y "hasta" son días completos: desde las 00:00 de "desde" hasta antes de las 00:00 del día siguiente a "hasta".
        LocalDateTime inicio = desde == null ? null : desde.atStartOfDay();
        LocalDateTime finExclusivo = hasta == null ? null : hasta.plusDays(1).atStartOfDay();

        return repository.buscar(vacioANull(centro), vacioANull(tren), vacioANull(linea), estado, inicio, finExclusivo)
                .stream()
                .map(MuestraMapper::toDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public MuestraDto obtener(String id) {
        return repository.findById(id)
                .map(MuestraMapper::toDto)
                .orElseThrow(() -> new MuestraNoEncontradaException(id));
    }

    /**
     * Busca por el ID corto que muestra la app (los 8 primeros caracteres del UUID, sin importar mayúsculas).
     * 400 si no son 8 caracteres hexadecimales; 404 si no hay ninguna; 409 si hay más de una.
     */
    @Transactional(readOnly = true)
    public MuestraDto obtenerPorCodigo(String codigo) {
        String c = codigo == null ? "" : codigo.trim();
        if (!esCodigoCorto(c)) {
            throw new ValidacionCampoException("codigo",
                    "El código debe tener 8 caracteres hexadecimales (0-9, A-F), por ejemplo A9DDA450");
        }
        return obtener(idDesdeCodigo(c));
    }

    /**
     * Todos los endpoints con {id} aceptan el UUID completo o su ID corto (los 8 primeros caracteres,
     * el que muestra la app). Con un ID corto devuelve el UUID de la única muestra que empieza así:
     * 404 si no hay ninguna, 409 si hay varias. Cualquier otro valor se devuelve tal cual.
     */
    @Transactional(readOnly = true)
    public String resolverId(String idOCodigo) {
        String c = idOCodigo == null ? "" : idOCodigo.trim();
        return esCodigoCorto(c) ? idDesdeCodigo(c) : idOCodigo;
    }

    /**
     * Para PUT (crear o actualizar): si la URL trae el ID corto y el id del cuerpo empieza con él,
     * se usa el id del cuerpo (así también se puede CREAR con el ID corto en la URL).
     */
    @Transactional(readOnly = true)
    public String resolverIdParaGuardar(String idOCodigo, String idDelCuerpo) {
        String c = idOCodigo == null ? "" : idOCodigo.trim();
        if (esCodigoCorto(c) && idDelCuerpo != null
                && idDelCuerpo.toLowerCase(Locale.ROOT).startsWith(c.toLowerCase(Locale.ROOT))) {
            return idDelCuerpo;
        }
        return resolverId(idOCodigo);
    }

    private static boolean esCodigoCorto(String valor) {
        return valor.matches("^[0-9a-fA-F]{8}$");
    }

    private String idDesdeCodigo(String codigo) {
        // Los UUID se guardan en minúsculas
        List<Muestra> encontradas = repository.findByIdStartingWith(codigo.toLowerCase(Locale.ROOT));
        if (encontradas.isEmpty()) {
            throw MuestraNoEncontradaException.porCodigo(codigo.toUpperCase(Locale.ROOT));
        }
        if (encontradas.size() > 1) {
            throw new CodigoAmbiguoException(codigo.toUpperCase(Locale.ROOT), encontradas.size());
        }
        return encontradas.get(0).getId();
    }

    /** Crea una muestra nueva. Si el id ya existe, responde 409 (no la pisa). */
    @Transactional
    public MuestraDto crear(MuestraDto dto, String username) {
        verificarEstadoPermitido(usuarioService.obtener(username).getRol(), dto.estado());
        if (repository.existsById(dto.id())) {
            throw new MuestraDuplicadaException(dto.id());
        }
        Muestra nueva = new Muestra();
        nueva.setId(dto.id());
        Usuario u = usuarioService.obtener(username);
        verificarDueno(u, dto.operador());
        return guardar(dto, nueva, u);
    }

    /**
     * Crea o actualiza (upsert) por id. Es lo que usa la sincronización:
     * enviar la misma muestra dos veces la actualiza, nunca la duplica.
     */
    @Transactional
    public ResultadoUpsert crearOActualizar(String id, MuestraDto dto, String username) {
        if (!id.equals(dto.id())) {
            throw new IdNoCoincideException(id, dto.id());
        }
        Usuario u = usuarioService.obtener(username);
        Rol rol = u.getRol();
        verificarEstadoPermitido(rol, dto.estado());
        Muestra existente = repository.findById(id).orElse(null);

        // Una muestra que el supervisor ya validó queda cerrada para el operario:
        // si su teléfono sincroniza una versión vieja, no debe pisar la validación.
        if (existente != null && existente.getEstado() == EstadoRevision.VALIDADA && rol == Rol.OPERARIO) {
            throw new MuestraYaValidadaException();
        }
        verificarDueno(u, dto.operador());
        if (existente != null) {
            verificarDueno(u, existente.getOperador());
        }
        boolean creada = existente == null;

        Muestra muestra = creada ? new Muestra() : existente;
        muestra.setId(id);
        return new ResultadoUpsert(guardar(dto, muestra, u), creada);
    }

    /**
     * Cambio de estado hecho por un supervisor (la URL ya está restringida a SUPERVISOR en SecurityConfig).
     * OBSERVADA exige comentario. Guarda quién revisó y cuándo.
     */
    @Transactional
    public MuestraDto cambiarEstado(String id, CambioEstadoDto cambio, String username) {
        Muestra muestra = repository.findById(id).orElseThrow(() -> new MuestraNoEncontradaException(id));

        String comentario = cambio.comentario() == null ? "" : cambio.comentario().trim();
        if (cambio.estado() == EstadoRevision.OBSERVADA && comentario.isEmpty()) {
            throw new ValidacionCampoException("comentario",
                    "Para observar una muestra escribe qué debe corregir el operador");
        }

        muestra.setEstado(cambio.estado());
        // Al observar se guarda el comentario; en cualquier otro estado se limpia la observación anterior.
        muestra.setComentarioRevision(cambio.estado() == EstadoRevision.OBSERVADA ? comentario : null);
        muestra.setRevisadoPor(usuarioService.obtener(username).getNombre());
        muestra.setActualizadoEn(LocalDateTime.now());
        return MuestraMapper.toDto(repository.save(muestra));
    }

    /**
     * Regla de negocio: un OPERARIO solo puede dejar la muestra en BORRADOR o ENVIADA.
     * Observar o validar es trabajo del SUPERVISOR. Si no se cumple → 403 con mensaje claro.
     */
    static void verificarEstadoPermitido(Rol rol, EstadoRevision estado) {
        if (rol == Rol.OPERARIO && !ESTADOS_OPERARIO.contains(estado)) {
            throw new AccionNoPermitidaException(
                    "Un operario solo puede guardar muestras en BORRADOR o ENVIADA. "
                            + "Solo un supervisor puede dejarlas en " + estado + ".");
        }
    }

    /** Un operario solo puede tocar sus propias muestras. */
    private static void verificarDueno(Usuario u, String operador) {
        if (u.getRol() == Rol.OPERARIO && (operador == null || !operador.trim().equalsIgnoreCase(u.getNombre().trim()))) {
            throw new AccionNoPermitidaException("Solo puedes modificar tus propias muestras.");
        }
    }

    @Transactional(readOnly = true)
    public void verificarPuedeCambiarFoto(String id, String username) {
        Muestra m = repository.findById(id).orElseThrow(() -> new MuestraNoEncontradaException(id));
        Usuario u = usuarioService.obtener(username);
        verificarDueno(u, m.getOperador());
        if (u.getRol() == Rol.OPERARIO && m.getEstado() == EstadoRevision.VALIDADA) {
            throw new MuestraYaValidadaException();
        }
    }

    @Transactional
    public void eliminar(String id) {
        if (!repository.existsById(id)) {
            throw new MuestraNoEncontradaException(id);
        }
        repository.deleteById(id);
    }

    private MuestraDto guardar(MuestraDto dto, Muestra muestra, Usuario u) {
        EstadoRevision antes = muestra.getEstado();
        String comentarioAntes = muestra.getComentarioRevision();
        String revisorAntes = muestra.getRevisadoPor();
        boolean revision = dto.estado() == EstadoRevision.OBSERVADA || dto.estado() == EstadoRevision.VALIDADA;
        if (dto.estado() == EstadoRevision.OBSERVADA
                && (dto.comentarioRevision() == null || dto.comentarioRevision().isBlank())) {
            throw new ValidacionCampoException("comentario", "Para observar una muestra escribe qué debe corregir");
        }
        MuestraMapper.copiarEnEntidad(dto, muestra);
        // Los datos de revisión los decide el servidor, no el cliente.
        if (revision) {
            if (dto.estado() == EstadoRevision.VALIDADA) muestra.setComentarioRevision(null);
            muestra.setRevisadoPor(antes == dto.estado() && revisorAntes != null ? revisorAntes : u.getNombre());
        } else {
            muestra.setComentarioRevision(dto.comentarioRevision() == null ? null : comentarioAntes);
            muestra.setRevisadoPor(dto.revisadoPor() == null ? null : revisorAntes);
        }
        muestra.setActualizadoEn(LocalDateTime.now());
        return MuestraMapper.toDto(repository.save(muestra));
    }

    private static String vacioANull(String valor) {
        return (valor == null || valor.isBlank()) ? null : valor;
    }
}
