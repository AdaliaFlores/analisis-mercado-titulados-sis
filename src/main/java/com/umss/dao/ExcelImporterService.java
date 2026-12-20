package com.umss.dao;

import org.apache.poi.ss.usermodel.*;

import java.io.InputStream;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ExcelImporterService {

    private static final double UMBRAL = 0.60;
    // Diferencia mínima entre el mejor y el segundo mejor para evitar asignaciones ambiguas. 
    private static final double MARGEN_AMBIGUEDAD = 0.05;
    private static final int LONGITUD_MIN_CONTENCION = 12;
    private static final int MIN_PALABRAS_SOLAPADAS = 3;
    private static final int MIN_RESPUESTAS_DEDUPE = 15;
    private static final int MAX_DETALLES_RECHAZO = 20;

    // Numeración inicial de las preguntas: "1)", "2)", "3.", "4 -" (se ignora al comparar). 
    private static final Pattern PATRON_NUMERACION = Pattern.compile("^\\s*\\d{1,3}\\s*[).:,-]\\s*");
    private static final Pattern PATRON_CODIGO =
            Pattern.compile("^\\s*(?:pregunta|p)\\s*[_-]?\\s*(\\d{1,3})\\s*[).:,-]?\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Set<String> OPCIONES_OTRO = new HashSet<>(Arrays.asList("otro", "otros", "otra", "otras"));

    private static final Set<String> STOPWORDS = new HashSet<>(Arrays.asList(
            "el", "la", "los", "las", "un", "una", "unos", "unas", "de", "del", "y", "o", "u",
            "a", "al", "en", "con", "por", "para", "que", "se", "su", "sus", "es", "son", "lo",
            "le", "les", "me", "mi", "como", "mas", "muy", "ya", "si", "no", "ni",
            "cual", "cuales", "donde", "cuantos", "cuanto", "ha", "han", "he",
            "esta", "estan", "hay", "fue", "ser", "entre", "sobre", "desde", "hasta",
            "mismo", "misma", "dicho", "dicha"));

    private static volatile long ultimaBaseMillis = 0;
    private static final Set<String> LOGS_VALIDACION = Collections.synchronizedSet(new HashSet<>());
    private static final Map<String, String> ALIAS_NORMALIZADOS = crearAliases();

    private static Map<String, String> crearAliases() {
        Map<String, String> m = new HashMap<>();
        // Alias seguros por diferencias menores de redacción observadas en datos reales/exportaciones.
        String a1 = normalizarValor("Ofertas laborales con remuneración muy bajas");
        String b1 = normalizarValor("Ofertas laborales con remuneración muy baja");
        m.put(a1, b1);
        m.put(b1, a1);
        String a2 = normalizarValor("Habilidades deficientes en las entrevistas");
        String b2 = normalizarValor("Habilidades deficientes en entrevistas");
        m.put(a2, b2);
        m.put(b2, a2);
        // Pregunta 6 (Empleadores): el Excel incluye "de la organización", la BD no.
        String a3 = normalizarValor("Sí, dependiendo del crecimiento o nuevos proyectos de la organización");
        String b3 = normalizarValor("Sí, dependiendo del crecimiento o nuevos proyectos");
        m.put(a3, b3);
        m.put(b3, a3);
        return m;
    }

    public static class Resultado {
        public int encuestas;
        public int respuestas;
        public int columnas;        // columnas asociadas a una pregunta de la BD
        public int columnasTotales; // columnas con encabezado no vacío
        public int duplicadas;      // filas omitidas porque ya existían en la BD
        public int rechazadas;      // filas omitidas por validación
        public final List<String> detallesRechazo = new ArrayList<>();

        public String mensaje() {
            StringBuilder sb = new StringBuilder();
            sb.append(encuestas).append(" encuesta(s) importada(s), ")
              .append(respuestas).append(" respuesta(s) en ")
              .append(columnas).append(" de ").append(columnasTotales).append(" columna(s).");
            if (duplicadas > 0) {
                sb.append(" Se omitieron ").append(duplicadas)
                  .append(" fila(s) porque ya existían en la base de datos.");
            }
            if (rechazadas > 0) {
                sb.append(" Se rechazaron ").append(rechazadas)
                  .append(" fila(s) por datos inválidos.");
                if (!detallesRechazo.isEmpty()) {
                    sb.append(" Detalle:");
                    int limite = Math.min(detallesRechazo.size(), MAX_DETALLES_RECHAZO);
                    for (int i = 0; i < limite; i++) {
                        sb.append(" [").append(detallesRechazo.get(i)).append("]");
                    }
                    if (detallesRechazo.size() > limite) {
                        sb.append(" ... y ").append(detallesRechazo.size() - limite).append(" error(es) más.");
                    }
                }
            }
            return sb.toString();
        }
    }

    public Resultado importar(InputStream excelInputStream, int encuestaId, Connection conn) throws Exception {
        Resultado res = new Resultado();
        LOGS_VALIDACION.clear();

        try (Workbook workbook = WorkbookFactory.create(excelInputStream)) {
            Sheet sheet = workbook.getSheetAt(0);
            int filaEncabezado = buscarFilaEncabezado(sheet);
            if (filaEncabezado < 0 || filaEncabezado >= sheet.getLastRowNum()) {
                throw new IllegalArgumentException("El archivo no tiene datos: se esperaba una fila de preguntas y al menos una fila de respuestas.");
            }

            Map<Integer, List<PreguntaBd>> preguntasPorEncuesta = cargarPreguntasPorEncuesta(conn);
            List<PreguntaBd> preguntas = preguntasPorEncuesta.getOrDefault(encuestaId, List.of());
            if (preguntas.isEmpty()) {
                throw new IllegalArgumentException("La encuesta " + encuestaId + " no tiene preguntas registradas en la base de datos.");
            }

            Row filaCabecera = sheet.getRow(filaEncabezado);
            Emparejamiento emparejamiento = emparejar(filaCabecera, preguntas);
            res.columnasTotales = emparejamiento.columnasTotales;

            // Evita importar, por ejemplo, el Excel de empleadores en la encuesta de titulados.
            // Se valida antes del mensaje genérico para poder indicar a qué encuesta pertenece el archivo.
            validarEncuesta(filaCabecera, encuestaId, preguntasPorEncuesta, emparejamiento, cargarTitulos(conn));

            if (emparejamiento.asignaciones.isEmpty()) {
                throw new IllegalArgumentException("Ninguna columna del Excel coincidió con las preguntas de la encuesta "
                        + encuestaId + ". Revise que la fila 1 contenga el texto de las preguntas.");
            }

            res.columnas = emparejamiento.asignaciones.size();
            insertarRespuestas(sheet, filaEncabezado, emparejamiento.asignaciones, encuestaId, conn, res);
        }
        return res;
    }

    public int importarRespuestasExcel(InputStream excelInputStream, int encuestaId, Connection connection) throws Exception {
        return importar(excelInputStream, encuestaId, connection).encuestas;
    }

    private static int buscarFilaEncabezado(Sheet sheet) {
        for (int i = sheet.getFirstRowNum(); i <= sheet.getLastRowNum(); i++) {
            Row fila = sheet.getRow(i);
            if (fila != null && !filaVacia(fila)) return i;
        }
        return -1;
    }

    /**
     * Compara los encabezados del Excel contra las preguntas de la encuesta solicitada
     * y contra las de las demás encuestas. Si otra encuesta coincide mejor, rechaza
     * la importación para no mezclar datos de titulados con empleadores.
     */
    private static void validarEncuesta(Row headerRow, int encuestaId,
                                        Map<Integer, List<PreguntaBd>> preguntasPorEncuesta,
                                        Emparejamiento propio,
                                        Map<Integer, String> titulos) {
        int mejorId = encuestaId;
        Emparejamiento mejor = propio;

        for (Map.Entry<Integer, List<PreguntaBd>> e : preguntasPorEncuesta.entrySet()) {
            if (e.getKey() == encuestaId) continue;
            Emparejamiento otra = emparejar(headerRow, e.getValue());
            if (otra.columnas > mejor.columnas
                    || (otra.columnas == mejor.columnas && otra.sumaScore > mejor.sumaScore)) {
                mejor = otra;
                mejorId = e.getKey();
            }
        }

        if (mejorId != encuestaId) {
            throw new IllegalArgumentException(
                    "El archivo parece corresponder a la encuesta de " + titulo(titulos, mejorId)
                    + " (" + mejor.columnas + " preguntas reconocidas), pero se intentó importar en la encuesta de "
                    + titulo(titulos, encuestaId) + ". Use el botón de importación correspondiente.");
        }
    }

    private static String titulo(Map<Integer, String> titulos, int encuestaId) {
        String t = titulos.get(encuestaId);
        return t == null || t.isBlank() ? "encuesta " + encuestaId : t.toLowerCase(Locale.ROOT);
    }

    private static Emparejamiento emparejar(Row headerRow, List<PreguntaBd> preguntas) {
        List<Candidato> candidatos = new ArrayList<>();
        int columnasTotales = 0;

        for (Cell celda : headerRow) {
            String encabezado = textoCelda(celda);
            String encNorm = normalizar(encabezado);
            if (encNorm.isEmpty()) continue;
            columnasTotales++;

            Matcher m = PATRON_CODIGO.matcher(encabezado.trim());
            if (m.matches()) {
                PreguntaBd objetivo = porId(preguntas, Integer.parseInt(m.group(1)));
                if (objetivo != null) {
                    candidatos.add(new Candidato(celda.getColumnIndex(), encabezado, objetivo, 1.0));
                    continue;
                }
            }

            // Similitud difusa: mejor y segundo mejor puntaje
            Set<String> encTokens = tokenizar(encNorm);
            double mejor = -1, segundo = -1;
            PreguntaBd mejorPregunta = null;
            for (PreguntaBd p : preguntas) {
                double s = similitud(encNorm, p.norm, encTokens, p.tokens);
                if (s > mejor) { segundo = mejor; mejor = s; mejorPregunta = p; }
                else if (s > segundo) { segundo = s; }
            }

            if (mejorPregunta == null || mejor < UMBRAL) continue;                    
            if (segundo >= UMBRAL && (mejor - segundo) < MARGEN_AMBIGUEDAD) continue;  

            candidatos.add(new Candidato(celda.getColumnIndex(), encabezado, mejorPregunta, mejor));
        }

        // El mejor puntaje gana: cada pregunta recibe como máximo UNA columna
        candidatos.sort((a, b) -> Double.compare(b.score, a.score));
        Set<Integer> preguntasUsadas = new HashSet<>();
        Map<Integer, Candidato> elegidas = new LinkedHashMap<>();

        for (Candidato cd : candidatos) {
            if (preguntasUsadas.add(cd.pregunta.id)) elegidas.put(cd.colIndex, cd);
        }

        List<Asignacion> asignaciones = new ArrayList<>();
        double sumaScore = 0;
        for (Candidato cd : elegidas.values()) {
            asignaciones.add(new Asignacion(cd.colIndex, cd.encabezado, cd.pregunta));
            sumaScore += cd.score;
        }
        asignaciones.sort(Comparator.comparingInt(a -> a.colIndex));
        return new Emparejamiento(asignaciones, sumaScore, columnasTotales);
    }

    private static void insertarRespuestas(Sheet sheet, int filaEncabezado, List<Asignacion> asignaciones,
                                           int encuestaId, Connection conn, Resultado res) throws Exception {
        long base;
        synchronized (ExcelImporterService.class) {
            long ahora = System.currentTimeMillis();
            base = Math.max(ahora, ultimaBaseMillis + (sheet.getLastRowNum() - filaEncabezado) + 2);
            ultimaBaseMillis = base;
        }

        Set<String> huellasExistentes = cargarHuellasExistentes(conn);

        String sql = "INSERT INTO respuestas (encuesta_id, pregunta_id, respuesta, fecha_registro, envio_id) "
                   + "VALUES (?, ?, ?, ?, ?::uuid)";

        int insertadas = 0, filas = 0, duplicadas = 0, rechazadas = 0;
        conn.setAutoCommit(false);
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            for (int i = filaEncabezado + 1; i <= sheet.getLastRowNum(); i++) {
                Row fila = sheet.getRow(i);
                if (fila == null || filaVacia(fila)) continue;

                Map<Integer, String> valores = new LinkedHashMap<>();
                List<String> erroresFila = new ArrayList<>();
                int numeroFilaExcel = i + 1; // 1-based para el usuario

                for (Asignacion a : asignaciones) {
                    String valorCelda = textoCelda(fila.getCell(a.colIndex));
                    String valor = valorCelda.trim();
                    String error = validarValor(a.pregunta, valor);
                    if (error != null) {
                        erroresFila.add("fila " + numeroFilaExcel + ", columna \"" + nombreColumna(a) + "\": " + error);
                        continue;
                    }
                    if (!valor.isEmpty()) {
                        // "Email de contacto" se guarda tal cual viene en el Excel (sin formatearlo).
                        // El resto de columnas conserva su normalización habitual.
                        String guardado = (a.pregunta.esEmailContacto && a.pregunta.opcionesNormalizadas.isEmpty())
                                ? valorCelda
                                : normalizarValorParaGuardar(a.pregunta, valor);
                        valores.put(a.pregunta.id, guardado);
                    }
                }

                if (!erroresFila.isEmpty()) {
                    rechazadas++;
                    // Registrar solo el primer error por fila para que el resumen sea legible
                    res.detallesRechazo.add(erroresFila.get(0));
                    continue;
                }

                if (valores.isEmpty()) continue;

                // Si la misma combinación de respuestas ya está en la BD, no se inserta otra vez.
                String huella = huella(encuestaId, valores);
                if (huella != null && !huellasExistentes.add(huella)) {
                    duplicadas++;
                    continue;
                }

                String envioId = UUID.randomUUID().toString();
                Timestamp fecha = new Timestamp(base + (i - filaEncabezado));

                for (Map.Entry<Integer, String> e : valores.entrySet()) {
                    stmt.setInt(1, encuestaId);
                    stmt.setInt(2, e.getKey());
                    stmt.setString(3, e.getValue());
                    stmt.setTimestamp(4, fecha);
                    stmt.setString(5, envioId);
                    stmt.addBatch();
                    insertadas++;
                }
                filas++;
            }
            stmt.executeBatch();
            conn.commit();
        } catch (Exception e) {
            conn.rollback();
            throw e;
        } finally {
            conn.setAutoCommit(true);
        }
        res.encuestas = filas;
        res.respuestas = insertadas;
        res.duplicadas = duplicadas;
        res.rechazadas = rechazadas;
    }

    private static String nombreColumna(Asignacion a) {
        if (a.encabezado != null && !a.encabezado.trim().isEmpty()) return a.encabezado.trim();
        return a.pregunta.texto;
    }

    /**
     * Valida un valor de celda contra la definición de la pregunta.
     * @return null si es válido; mensaje de error si es inválido.
     */
    private static String validarValor(PreguntaBd pregunta, String valor) {
        String v = valor == null ? "" : valor.trim();

        if (v.isEmpty()) {
            if (pregunta.obligatoriaClave) {
                return "la respuesta es obligatoria";
            }
            return null;
        }

        // Nota: el campo "Email de contacto" NO se valida por formato.
        // Se conserva tal como viene en el Excel (o vacío si la celda está vacía).

        // Teléfono: validación suave (solo si parece teléfono y tiene contenido obviamente no numérico con letras raras)
        // No rechazamos teléfonos con formatos variados para no romper datos reales.

        // Pregunta cerrada (tiene opciones): el valor debe coincidir con una opción permitida.
        if (!pregunta.opcionesNormalizadas.isEmpty()) {
            return validarValorCerrado(pregunta, v);
        }

        // Texto abierto: sin restricción de catálogo.
        return null;
    }

    private static String validarValorCerrado(PreguntaBd pregunta, String valor) {
        String v = valor == null ? "" : valor.trim();

        // Valor que viene como arreglo JSON (ej. ["Desarrollo","Computo"]).
        if (v.startsWith("[") && v.endsWith("]")) {
            List<String> items = PreguntaBd.parseOpciones(v);
            if (items.isEmpty()) {
                return pregunta.obligatoriaClave ? "la respuesta es obligatoria" : null;
            }
            for (String item : items) {
                String err = validarItemContraOpciones(pregunta, item);
                if (err != null) return err;
            }
            return null;
        }

        // 1) Primero intentar como opción única. Esto evita romper valores de una sola
        //    opción que contienen comas dentro de paréntesis, por ejemplo:
        //    "Técnico (desarrollo de software, redes, bases de datos)".
        // No registrar log en este intento: una lista válida suele fallar como opción única.
        String errorSimple = validarItemContraOpciones(pregunta, v, false);
        if (errorSimple == null) return null;

        // 2) Si no coincide como opción única, probar como lista de selección múltiple.
        //    separarOpciones() respeta las comas internas de paréntesis.
        boolean pareceLista = pregunta.esSeleccionMultiple
                || v.contains(";") || v.contains("|") || v.contains(",");
        if (pareceLista) {
            List<String> items = separarOpciones(v);
            if (items.size() > 1) {
                for (String item : items) {
                    String err = validarItemContraOpciones(pregunta, item);
                    if (err != null) return validarItemContraOpciones(pregunta, v, true); // conservar el motivo original
                }
                return null;
            }
        }

        // Rechazo definitivo: registrar una única vez el valor original completo.
        return validarItemContraOpciones(pregunta, v, true);
    }

    private static String validarItemContraOpciones(PreguntaBd pregunta, String item) {
        return validarItemContraOpciones(pregunta, item, true);
    }

    private static String validarItemContraOpciones(PreguntaBd pregunta, String item, boolean logRechazo) {
        String limpio = item == null ? "" : item.trim();
        if (limpio.isEmpty()) return null;

        // Pregunta 9 de Empleadores: al existir "Otro" en el catálogo, se aceptan
        // cargos escritos libremente (ej. "Docentes") sin exigir catálogo cerrado.
        if (pregunta.aceptaItemLibreConOtro) return null;

        // Comparación por dos vistas del mismo texto:
        //  - normal: conserva el contenido de paréntesis (solo quita los signos).
        //  - sin aclaraciones: elimina "(...)", para aceptar textos que la BD guarda sin el detalle.
        String norm = normalizarValor(limpio);
        String normSin = normalizarSinAclaraciones(limpio);
        if (coincideOpcion(pregunta, norm, normSin)) {
            return null;
        }

        // Alias explícitos seguros (diferencias menores de redacción en datos reales/exportaciones).
        String normAlias = ALIAS_NORMALIZADOS.get(norm);
        if (normAlias == null) normAlias = ALIAS_NORMALIZADOS.get(normSin);
        if (normAlias != null && coincideOpcion(pregunta, normAlias, normAlias)) {
            return null;
        }

        // Permitir "Otro: detalle" si "Otro/Otra/Otros/Otras" es una opción válida.
        int dosPuntos = limpio.indexOf(':');
        if (dosPuntos >= 0) {
            String prefijo = normalizarSinAclaraciones(limpio.substring(0, dosPuntos));
            String detalle = limpio.substring(dosPuntos + 1).trim();
            if (OPCIONES_OTRO.contains(prefijo) && pregunta.tieneOpcionOtro && !detalle.isEmpty()) {
                return null;
            }
        }

        // Permitir un punto final sobrante: "Opción." == "Opción".
        String sinPunto = limpio.replaceAll("\\.$", "").trim();
        if (!sinPunto.equals(limpio)
                && coincideOpcion(pregunta, normalizarValor(sinPunto), normalizarSinAclaraciones(sinPunto))) {
            return null;
        }

        // Exportaciones truncan textos largos con "..." o "…". Detectar el elipsis
        // sobre el texto original (antes de normalizar, porque la normalización quita puntos).
        String prefijoCrudo = prefijoTruncado(limpio);
        if (prefijoCrudo != null && prefijoCoincideUnico(pregunta, prefijoCrudo)) {
            return null;
        }

        // Diagnóstico en consola: ayuda a detectar diferencias reales de catálogo/formato.
        String claveLog = pregunta.id + "|" + norm + "|" + normSin + "|" + prefijoCrudo;
        if (logRechazo && LOGS_VALIDACION.add(claveLog)) {
            System.err.println("[IMPORT-VALIDACION] Valor rechazado en pregunta '" + recortar(pregunta.texto, 80) + "'");
            System.err.println("  Valor original: " + recortar(limpio, 160));
            System.err.println("  Valor normalizado: " + recortar(norm, 160));
            System.err.println("  Sin aclaraciones: " + recortar(normSin, 160));
            if (prefijoCrudo != null) {
                System.err.println("  Prefijo truncado detectado: " + recortar(prefijoCrudo, 160));
            }
            Set<String> opcionesUnicas = new LinkedHashSet<>(pregunta.opcionCanonicaPorNormalizada.values());
            System.err.println("  Opciones BD (" + opcionesUnicas.size() + "):");
            int mostradas = 0;
            for (String op : opcionesUnicas) {
                System.err.println("   - " + recortar(op, 160));
                mostradas++;
                if (mostradas >= 30) {
                    System.err.println("   - ... (" + (opcionesUnicas.size() - mostradas) + " más)");
                    break;
                }
            }
        }

        return "valor no permitido: \"" + recortar(limpio, 60) + "\"";
    }

    /** true si el texto normalizado coincide con alguna opción de BD en cualquiera de sus dos vistas. */
    private static boolean coincideOpcion(PreguntaBd pregunta, String norm, String normSin) {
        return pregunta.opcionesNormalizadas.contains(norm)
                || pregunta.opcionesNormalizadas.contains(normSin)
                || pregunta.opcionesNormalizadasSinParentesis.contains(norm)
                || pregunta.opcionesNormalizadasSinParentesis.contains(normSin);
    }

    /**
     * Acepta un prefijo truncado solo si apunta a una única opción de forma inequívoca,
     * o si el prefijo es suficientemente largo para elegir la coincidencia más corta.
     */
    private static boolean prefijoCoincideUnico(PreguntaBd pregunta, String prefijoCrudo) {
        String pn = normalizarValor(prefijoCrudo);
        String pns = normalizarSinAclaraciones(prefijoCrudo);
        if (pn.isEmpty() && pns.isEmpty()) return false;

        Set<String> candidatas = new HashSet<>();
        candidatas.addAll(pregunta.opcionesNormalizadas);
        candidatas.addAll(pregunta.opcionesNormalizadasSinParentesis);

        Set<String> coincidencias = new HashSet<>();
        String mejor = null;
        for (String op : candidatas) {
            boolean ok = (!pn.isEmpty() && op.startsWith(pn)) || (!pns.isEmpty() && op.startsWith(pns));
            if (!ok) continue;
            coincidencias.add(pregunta.opcionCanonicaPorNormalizada.getOrDefault(op, op));
            if (mejor == null || op.length() < mejor.length()) mejor = op;
        }
        if (coincidencias.size() == 1) return true;
        return coincidencias.size() > 1 && pns.length() >= 25 && mejor != null;
    }

    private static String normalizarValorParaGuardar(PreguntaBd pregunta, String valor) {
        // No alteramos el contenido; solo trim. La validación ya aceptó case/espacios.
        // Para opciones cerradas simples, preferimos guardar la forma canónica si coincide.
        if (pregunta.opcionesNormalizadas.isEmpty()) return valor.trim();
        String v = valor.trim();
        if (v.contains(";") || v.contains("|") || pregunta.esSeleccionMultiple) return v;
        String norm = normalizarValor(v);
        String canonica = pregunta.opcionCanonicaPorNormalizada.get(norm);
        return canonica != null ? canonica : v;
    }

    /**
     * Huella estable de una fila: encuesta + pares (pregunta, respuesta normalizada) ordenados.
     * Devuelve null si la fila tiene muy pocas respuestas (para no confundir encuestados distintos).
     */
    static String huella(int encuestaId, Map<Integer, String> valores) {
        List<String> partes = new ArrayList<>();
        for (Map.Entry<Integer, String> e : valores.entrySet()) {
            String v = normalizarValor(e.getValue());
            if (!v.isEmpty()) partes.add(e.getKey() + "=" + v);
        }
        if (partes.size() < MIN_RESPUESTAS_DEDUPE) return null;
        Collections.sort(partes);
        return encuestaId + "|" + String.join("|", partes);
    }

    //Huellas de todos los envíos ya guardados, para detectar archivos ya importados.
    private static Set<String> cargarHuellasExistentes(Connection conn) throws Exception {
        Set<String> huellas = new HashSet<>();
        Map<String, List<String>> porEnvio = new LinkedHashMap<>();

        String sql = "SELECT encuesta_id, envio_id, pregunta_id, respuesta FROM respuestas "
                   + "WHERE envio_id IS NOT NULL ORDER BY encuesta_id, envio_id, pregunta_id";
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                String clave = rs.getInt("encuesta_id") + ":" + rs.getString("envio_id");
                String valor = normalizarValor(rs.getString("respuesta"));
                if (valor.isEmpty()) continue;
                porEnvio.computeIfAbsent(clave, k -> new ArrayList<>())
                        .add(rs.getInt("pregunta_id") + "=" + valor);
            }
        }

        for (Map.Entry<String, List<String>> e : porEnvio.entrySet()) {
            if (e.getValue().size() < MIN_RESPUESTAS_DEDUPE) continue;
            Collections.sort(e.getValue());
            String encuestaId = e.getKey().substring(0, e.getKey().indexOf(':'));
            huellas.add(encuestaId + "|" + String.join("|", e.getValue()));
        }
        return huellas;
    }

    // Vista "normal": minúsculas, sin tildes, sin puntuación suelta, espacios colapsados.
    // Conserva el contenido de paréntesis para no perder opciones como
    // "Técnico (desarrollo de software, redes, bases de datos)".
    private static String normalizarValor(String texto) {
        return normalizarBase(texto, false);
    }

    // Vista "sin aclaraciones": igual que la anterior pero eliminando "(...)".
    // Se usa solo como comparación alternativa para aceptar texto que la BD guarda sin el detalle.
    private static String normalizarSinAclaraciones(String texto) {
        return normalizarBase(texto, true);
    }

    private static String normalizarBase(String texto, boolean quitarAclaraciones) {
        if (texto == null) return "";
        String s = texto.replace('\u00A0', ' '); // NBSP -> espacio normal
        if (quitarAclaraciones) {
            String anterior;
            do {
                anterior = s;
                s = s.replaceAll("\\([^)]*\\)", " ");
            } while (!s.equals(anterior));
        }
        s = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        s = s.toLowerCase(Locale.ROOT);
        // Unificar guiones/rayas
        s = s.replace('–', '-').replace('—', '-').replace('−', '-');
        // Quitar puntuación/símbolos sueltos que suelen variar en exportaciones.
        // Los paréntesis se eliminan como signo, pero su contenido se conserva en la vista normal.
        s = s.replaceAll("[.\\-_,;:!¡?¿\"'()\\[\\]{}\\/\\\\]+", " ");
        s = s.replaceAll("\\s+", " ").trim();
        // Colapsar espacios dentro de siglas/secuencias de letras sueltas: "r r h h" -> "rrhh"
        String prev;
        do {
            prev = s;
            s = s.replaceAll("(?<=\\b\\p{L})\\s+(?=\\p{L}\\b)", "");
        } while (!s.equals(prev));
        return s.replaceAll("\\s+", " ").trim();
    }

    private static double similitud(String aNorm, String bNorm, Set<String> aTokens, Set<String> bTokens) {
        if (aNorm.isEmpty() || bNorm.isEmpty()) return 0;
        if (aNorm.equals(bNorm)) return 1.0;

        double mejor = 0;
        String corto = aNorm.length() <= bNorm.length() ? aNorm : bNorm;
        String largo = corto.equals(aNorm) ? bNorm : aNorm;
        if (corto.length() >= LONGITUD_MIN_CONTENCION && largo.contains(corto)) {
            mejor = Math.max(mejor, 0.75 + 0.25 * ((double) corto.length() / largo.length()));
        }

        // tolera typos y variaciones
        mejor = Math.max(mejor, diceBigramas(aNorm, bNorm));
        mejor = Math.max(mejor, jaccard(aTokens, bTokens));

        // Solapamiento: cubre el caso de una versión más corta de la misma pregunta
        mejor = Math.max(mejor, solapamiento(aTokens, bTokens));

        return Math.min(mejor, 1.0);
    }

    private static double diceBigramas(String a, String b) {
        if (a.length() < 2 || b.length() < 2) return a.equals(b) ? 1.0 : 0.0;
        Map<String, Integer> freq = new HashMap<>();
        for (int i = 0; i < a.length() - 1; i++) freq.merge(a.substring(i, i + 2), 1, Integer::sum);
        int comun = 0;
        for (int i = 0; i < b.length() - 1; i++) {
            String g = b.substring(i, i + 2);
            Integer c = freq.get(g);
            if (c != null && c > 0) { freq.put(g, c - 1); comun++; }
        }
        return (2.0 * comun) / ((a.length() - 1) + (b.length() - 1));
    }

    private static double jaccard(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) return 0;
        int comun = 0;
        for (String s : a) if (b.contains(s)) comun++;
        int union = a.size() + b.size() - comun;
        return union == 0 ? 0 : (double) comun / union;
    }

    private static double solapamiento(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) return 0;
        int min = Math.min(a.size(), b.size());
        if (min < MIN_PALABRAS_SOLAPADAS) return 0;
        int comun = 0;
        for (String s : a) if (b.contains(s)) comun++;
        return (double) comun / min;
    }

    private static String normalizar(String texto) {
        if (texto == null) return "";
        String s = Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        s = s.toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            sb.append(Character.isLetterOrDigit(ch) ? ch : ' ');
        }
        s = sb.toString().replaceAll("\\s+", " ").trim();
        // Quita la numeración inicial ("1)", "2)") para que no influya en la comparación
        return PATRON_NUMERACION.matcher(s).replaceFirst("").trim();
    }

    private static Set<String> tokenizar(String normalizado) {
        Set<String> tokens = new HashSet<>();
        for (String w : normalizado.split(" ")) {
            if (w.isEmpty() || STOPWORDS.contains(w)) continue;
            if (w.length() > 3 && w.endsWith("s")) w = w.substring(0, w.length() - 1);
            tokens.add(w);
        }
        return tokens;
    }

    private static Map<Integer, List<PreguntaBd>> cargarPreguntasPorEncuesta(Connection conn) throws Exception {
        Map<Integer, List<PreguntaBd>> mapa = new LinkedHashMap<>();
        String sql = "SELECT id, encuesta_id, texto_pregunta, tipo_pregunta, opciones::text AS opciones, formato "
                   + "FROM preguntas ORDER BY encuesta_id, id";
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                PreguntaBd p = new PreguntaBd();
                p.id = rs.getInt("id");
                p.texto = rs.getString("texto_pregunta");
                p.norm = normalizar(p.texto);
                p.tokens = tokenizar(p.norm);
                p.tipo = rs.getString("tipo_pregunta");
                p.opcionesRaw = rs.getString("opciones");
                p.formato = rs.getString("formato");
                p.inicializarReglas();
                mapa.computeIfAbsent(rs.getInt("encuesta_id"), k -> new ArrayList<>()).add(p);
            }
        }
        return mapa;
    }

    private static Map<Integer, String> cargarTitulos(Connection conn) throws Exception {
        Map<Integer, String> titulos = new LinkedHashMap<>();
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT id, titulo FROM encuestas ORDER BY id")) {
            while (rs.next()) {
                titulos.put(rs.getInt("id"), rs.getString("titulo"));
            }
        }
        return titulos;
    }

    private static PreguntaBd porId(List<PreguntaBd> preguntas, int id) {
        for (PreguntaBd p : preguntas) if (p.id == id) return p;
        return null;
    }

    private static String textoCelda(Cell cell) {
        if (cell == null) return "";
        switch (cell.getCellType()) {
            case STRING:  return cell.getStringCellValue();
            case NUMERIC:
                if (DateUtil.isCellDateFormatted(cell)) return cell.getDateCellValue().toString();
                double v = cell.getNumericCellValue();
                return v == (long) v ? String.valueOf((long) v) : String.valueOf(v);
            case BOOLEAN: return String.valueOf(cell.getBooleanCellValue());
            case FORMULA:
                try { return cell.getStringCellValue(); } catch (Exception e) { return cell.getCellFormula(); }
            default:      return "";
        }
    }

    private static boolean filaVacia(Row row) {
        for (int c = row.getFirstCellNum(); c < row.getLastCellNum(); c++) {
            Cell cell = row.getCell(c);
            if (cell != null && !textoCelda(cell).trim().isEmpty()) return false;
        }
        return true;
    }

    /**
     * Separa una selección múltiple por ';', '|' o ',' SOLO cuando la coma está fuera de paréntesis.
     * Así no se rompen opciones como "(desarrollo de software, administración de sistemas, redes)".
     */
    private static List<String> separarOpciones(String texto) {
        List<String> items = new ArrayList<>();
        if (texto == null) return items;
        int nivel = 0;
        StringBuilder actual = new StringBuilder();
        for (char ch : texto.toCharArray()) {
            if (ch == '(') nivel++;
            if (ch == ')') nivel = Math.max(0, nivel - 1);
            if ((ch == ';' || ch == ',' || ch == '|') && nivel == 0) {
                String item = actual.toString().trim();
                if (!item.isEmpty()) items.add(item);
                actual.setLength(0);
            } else {
                actual.append(ch);
            }
        }
        String item = actual.toString().trim();
        if (!item.isEmpty()) items.add(item);
        return items;
    }

    private static String recortar(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }

    /**
     * Detecta elipsis ("..." o "…") en el texto original del Excel y devuelve el prefijo
     * previo, ya limpio de paréntesis y puntuación final. Se exige un prefijo mínimo para evitar
     * coincidencias accidentales. Se llama ANTES de normalizar, porque la normalización
     * elimina los puntos y haría invisible el truncamiento.
     */
    private static String prefijoTruncado(String texto) {
        if (texto == null) return null;
        String s = texto.replace('\u00A0', ' ').trim();
        String prefijo = null;

        int pos = s.indexOf("...");
        if (pos >= 0) {
            prefijo = s.substring(0, pos).trim();
        } else {
            pos = s.indexOf('…');
            if (pos >= 0) prefijo = s.substring(0, pos).trim();
        }
        if (prefijo == null && s.endsWith("..")) {
            prefijo = s.substring(0, s.length() - 2).trim();
        }
        if (prefijo == null) return null;

        // Si la elipsis estaba dentro de un paréntesis sin cerrar, quedarse con el texto anterior.
        int apertura = prefijo.lastIndexOf('(');
        if (apertura >= 0 && prefijo.indexOf(')', apertura) < 0) {
            prefijo = prefijo.substring(0, apertura).trim();
        }
        prefijo = prefijo.replaceAll("[\\s\\.,;:()]+$", "").trim();
        return prefijo.length() >= 10 ? prefijo : null;
    }

    private static class PreguntaBd {
        int id;
        String texto;
        String norm;
        Set<String> tokens;
        String tipo;
        String opcionesRaw;
        String formato;
        final Set<String> opcionesNormalizadas = new HashSet<>();
        final Set<String> opcionesNormalizadasSinParentesis = new HashSet<>();
        final Map<String, String> opcionCanonicaPorNormalizada = new LinkedHashMap<>();
        boolean tieneOpcionOtro;
        boolean esEmailContacto;
        boolean esTelefono;
        boolean esEnlace;
        boolean esSeleccionMultiple;
        boolean aceptaItemLibreConOtro;
        boolean obligatoriaClave;

        void inicializarReglas() {
            String tNorm = normalizarTexto(texto);
            esEmailContacto = contieneAlguno(tNorm,
                    "email de contacto", "e-mail de contacto", "e mail de contacto",
                    "correo de contacto", "correo electronico de contacto");
            esTelefono = contieneAlguno(tNorm, "telefono", "telefonico", "celular", "whatsapp", "whatasapp");
            esEnlace = contieneAlguno(tNorm, "linkedin", "link de", "url", "sitio web");
            esSeleccionMultiple = "CHECKBOX".equalsIgnoreCase(tipo)
                    || tNorm.contains("indique 5 asignaturas")
                    || tNorm.contains("puede seleccionar mas de una")
                    || tNorm.contains("que tipo de cargos desempenan")
                    || tNorm.contains("(puede seleccionar mas de una opcion)");
            obligatoriaClave = esObligatoriaClave(tNorm);
            cargarOpciones();
            // Pregunta 9 de Empleadores: tiene "Otro" en BD y admite cargos escritos libremente
            // (por ejemplo "Docentes") además de las opciones cerradas.
            aceptaItemLibreConOtro = esSeleccionMultiple && tieneOpcionOtro
                    && tNorm.contains("que tipo de cargos desempenan");
        }

        private boolean esObligatoriaClave(String tNorm) {
            // Titulados
            if (tNorm.equals("edad que tiene actualmente")) return true;
            if (tNorm.equals("genero")) return true;
            // Empleadores
            if (tNorm.contains("tipo de organizacion")) return true;
            if (tNorm.contains("tamano de la organizacion")) return true;
            return false;
        }

        private void cargarOpciones() {
            List<String> opciones = parseOpciones(opcionesRaw);
            for (String op : opciones) {
                String opLimpia = op == null ? "" : op.replace('\u00A0', ' ').trim();
                String n = normalizarValor(opLimpia);
                String ns = normalizarSinAclaraciones(opLimpia);
                if (!n.isEmpty()) {
                    opcionesNormalizadas.add(n);
                    opcionCanonicaPorNormalizada.putIfAbsent(n, opLimpia);
                }
                if (!ns.isEmpty()) {
                    opcionesNormalizadasSinParentesis.add(ns);
                    opcionCanonicaPorNormalizada.putIfAbsent(ns, opLimpia);
                }
                if (OPCIONES_OTRO.contains(n) || OPCIONES_OTRO.contains(ns)) {
                    tieneOpcionOtro = true;
                }
            }
        }

        private static List<String> parseOpciones(String raw) {
            List<String> out = new ArrayList<>();
            if (raw == null) return out;
            String s = raw.trim();
            if (s.isEmpty() || "null".equalsIgnoreCase(s) || "[]".equals(s)) return out;
            // JSON array simple: ["A","B"] o con objetos; intentamos extraer strings.
            if (s.startsWith("[")) {
                // extrae contenidos entre comillas dobles
                Matcher m = Pattern.compile("\"((?:\\\\.|[^\"\\\\])*)\"").matcher(s);
                while (m.find()) {
                    String val = m.group(1).replace("\\\"", "\"").replace("\\n", "\n").trim();
                    if (!val.isEmpty()) out.add(val);
                }
                if (!out.isEmpty()) return out;
                // fallback: quitar corchetes y separar por coma
                s = s.substring(1, s.length() - 1);
            }
            // Separadores comunes
            for (String part : s.split("\\s*(?:;|\\||,(?![^\\(]*\\)))\\s*")) {
                String p = part.trim();
                if (p.startsWith("\"") && p.endsWith("\"") && p.length() >= 2) {
                    p = p.substring(1, p.length() - 1);
                }
                p = p.trim();
                if (!p.isEmpty() && !"null".equalsIgnoreCase(p)) out.add(p);
            }
            return out;
        }

        private static String normalizarTexto(String texto) {
            if (texto == null) return "";
            String s = Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
            return s.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
        }

        private static boolean contieneAlguno(String texto, String... needles) {
            for (String n : needles) if (texto.contains(n)) return true;
            return false;
        }
    }

    private static class Candidato {
        final int colIndex; final String encabezado; final PreguntaBd pregunta; final double score;
        Candidato(int colIndex, String encabezado, PreguntaBd pregunta, double score) {
            this.colIndex = colIndex; this.encabezado = encabezado; this.pregunta = pregunta; this.score = score;
        }
    }

    private static class Asignacion {
        final int colIndex;
        final String encabezado;
        final PreguntaBd pregunta;
        Asignacion(int colIndex, String encabezado, PreguntaBd pregunta) {
            this.colIndex = colIndex;
            this.encabezado = encabezado;
            this.pregunta = pregunta;
        }
    }

    private static class Emparejamiento {
        final List<Asignacion> asignaciones;
        final double sumaScore;
        final int columnasTotales;
        final int columnas;

        Emparejamiento(List<Asignacion> asignaciones, double sumaScore, int columnasTotales) {
            this.asignaciones = asignaciones;
            this.sumaScore = sumaScore;
            this.columnasTotales = columnasTotales;
            this.columnas = asignaciones.size();
        }
    }
}
