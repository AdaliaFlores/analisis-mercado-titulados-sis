package com.umss.dao;

import com.umss.config.Database;
import com.umss.model.CeldaCruce;
import com.umss.model.ConteoRespuesta;
import com.umss.model.DimensionRadar;
import com.umss.model.Encuesta;
import com.umss.model.IndicadorEscala;
import com.umss.model.Pregunta;
import com.umss.model.RegistroEmprendimiento;
import com.umss.model.RegistroDesempleo;
import com.umss.model.RespuestaDTO;

import java.sql.*;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import com.umss.model.ConteoPalabra;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;

import com.umss.model.AreaEmpleabilidad;
import com.umss.model.AreaInteresPosgrado;
import com.umss.model.ResultadoChi2;
import com.umss.util.CalculadoraBrechas;

public class EncuestaDAO {

    public static List<Encuesta> obtenerEncuestas() throws SQLException {
        List<Encuesta> lista = new ArrayList<>();
        String sql = "SELECT * FROM encuestas ORDER BY id";
        try (Connection conn = Database.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                Encuesta e = new Encuesta();
                e.setId(rs.getInt("id"));
                e.setTitulo(rs.getString("titulo"));
                e.setDestinatario(rs.getString("destinatario"));
                e.setDescripcion(rs.getString("descripcion"));
                lista.add(e);
            }
        }
        return lista;
    }

    public static List<Pregunta> obtenerPreguntasPorEncuesta(int encuestaId) throws SQLException {
        List<Pregunta> lista = new ArrayList<>();
        String sql = "SELECT * FROM preguntas WHERE encuesta_id = ? ORDER BY id";
        try (Connection conn = Database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, encuestaId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Pregunta p = new Pregunta();
                    p.setId(rs.getInt("id"));
                    p.setEncuestaId(rs.getInt("encuesta_id"));
                    p.setTextoPregunta(rs.getString("texto_pregunta"));
                    p.setTipoPregunta(rs.getString("tipo_pregunta"));
                    p.setOpciones(rs.getString("opciones"));
                    lista.add(p);
                }
            }
        }
        return lista;
    }

    /**
     * Devuelve una fila por envío con las respuestas de origen, entregable y
     * financiamiento. Se incluyen los envíos que respondieron p30 aunque les
     * falte p31 o p32, para poder informar los casos incompletos.
     */
    public static List<RegistroEmprendimiento> obtenerRegistrosEmprendimiento() throws SQLException {
        List<RegistroEmprendimiento> lista = new ArrayList<>();
        String sql = "SELECT MAX(CASE WHEN pregunta_id = 30 THEN TRIM(respuesta) END) AS origen, "
                   + "MAX(CASE WHEN pregunta_id = 31 THEN TRIM(respuesta) END) AS entregable, "
                   + "MAX(CASE WHEN pregunta_id = 32 THEN TRIM(respuesta) END) AS financiamiento "
                   + "FROM (SELECT " + claveEnvio("r") + " AS clave, r.pregunta_id, r.respuesta "
                   + "      FROM respuestas r "
                   + "      WHERE r.pregunta_id IN (30,31,32) "
                   + "        AND r.respuesta IS NOT NULL AND TRIM(r.respuesta) <> '') t "
                   + "GROUP BY clave "
                   + "HAVING MAX(CASE WHEN pregunta_id = 30 THEN 1 ELSE 0 END) = 1 "
                   + "ORDER BY origen, entregable, financiamiento";
        try (Connection conn = Database.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                lista.add(new RegistroEmprendimiento(
                        rs.getString("origen"),
                        rs.getString("entregable"),
                        rs.getString("financiamiento")));
            }
        }
        return lista;
    }

    /**
     * Devuelve una fila por envío con las variables del reporte de desempleo.
     * Se conservan todos los envíos con al menos una de las preguntas y no se
     * modifica la base de datos; las respuestas de texto se normalizan después.
     */
    public static List<RegistroDesempleo> obtenerRegistrosDesempleo() throws SQLException {
        List<RegistroDesempleo> lista = new ArrayList<>();
        String sql = "SELECT "
                + "MAX(CASE WHEN pregunta_id = 14 THEN TRIM(respuesta) END) AS situacion, "
                + "MAX(CASE WHEN pregunta_id = 13 THEN TRIM(respuesta) END) AS tiempo_desempleo, "
                + "MAX(CASE WHEN pregunta_id = 28 THEN TRIM(respuesta) END) AS razon, "
                + "MAX(CASE WHEN pregunta_id = 29 THEN TRIM(respuesta) END) AS experiencia, "
                + "MAX(CASE WHEN pregunta_id = 36 THEN TRIM(respuesta) END) AS primer_empleo, "
                + "MAX(CASE WHEN pregunta_id = 12 THEN TRIM(respuesta) END) AS vida_profesional "
                + "FROM (SELECT " + claveEnvio("r") + " AS clave, r.pregunta_id, r.respuesta "
                + "      FROM respuestas r "
                + "      WHERE r.pregunta_id IN (12,13,14,28,29,36) "
                + "        AND r.respuesta IS NOT NULL AND TRIM(r.respuesta) <> '') t "
                + "GROUP BY clave "
                + "ORDER BY situacion, razon";
        try (Connection conn = Database.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                lista.add(new RegistroDesempleo(
                        rs.getString("situacion"),
                        rs.getString("tiempo_desempleo"),
                        rs.getString("razon"),
                        rs.getString("experiencia"),
                        rs.getString("primer_empleo"),
                        rs.getString("vida_profesional")));
            }
        }
        return lista;
    }

    public static void guardarRespuestas(RespuestaDTO dto) throws SQLException {
        String sql = "INSERT INTO respuestas (envio_id, encuesta_id, pregunta_id, respuesta) VALUES (?, ?, ?, ?)";
        try (Connection conn = Database.getConnection()) {
            // Valida el payload completo antes de abrir la transacción de escritura.
            Map<Integer, String> respuestas = ReglasEncuesta.validar(conn, dto);

            conn.setAutoCommit(false);
            try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                java.util.UUID envioId = java.util.UUID.randomUUID();
                for (Map.Entry<Integer, String> entry : respuestas.entrySet()) {
                    stmt.setObject(1, envioId);
                    stmt.setInt(2, dto.getEncuestaId());
                    stmt.setInt(3, entry.getKey());
                    stmt.setString(4, entry.getValue());
                    stmt.addBatch();
                }
                stmt.executeBatch();
                conn.commit();
            } catch (Exception e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public static List<CeldaCruce> obtenerCruce(int preguntaX, int preguntaY) throws SQLException {
        List<CeldaCruce> lista = new ArrayList<>();
        String sql = "SELECT a.respuesta AS x, b.respuesta AS y, COUNT(*) AS total "
                   + "FROM respuestas a JOIN respuestas b ON " + claveEnvio("b") + " = " + claveEnvio("a") + " "
                   + "WHERE a.pregunta_id = ? AND b.pregunta_id = ? "
                   + "AND COALESCE(TRIM(a.respuesta),'') <> '' "
                   + "AND COALESCE(TRIM(b.respuesta),'') <> '' "
                   + "GROUP BY a.respuesta, b.respuesta "
                   + "ORDER BY a.respuesta, b.respuesta";
        try (Connection conn = Database.getConnection();
            PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, preguntaX);
            stmt.setInt(2, preguntaY);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    CeldaCruce c = new CeldaCruce();
                    c.setValorX(rs.getString("x"));
                    c.setValorY(rs.getString("y"));
                    c.setTotal(rs.getInt("total"));
                    lista.add(c);
                }
            }
        }
        return lista;
    }

    public static List<CeldaCruce> obtenerCruceFiltrado(int x, int y,
                                                        int f1Preg, String f1Val,
                                                        int f2Preg, String f2Val) throws SQLException {
        List<CeldaCruce> lista = new ArrayList<>();

        StringBuilder sql = new StringBuilder(
            "SELECT a.respuesta AS x, b.respuesta AS y, COUNT(*) AS total "
          + "FROM respuestas a JOIN respuestas b ON " + claveEnvio("b") + " = " + claveEnvio("a") + " "
          + "WHERE a.pregunta_id = ? AND b.pregunta_id = ? "
          + "  AND COALESCE(TRIM(a.respuesta),'') <> '' "
          + "  AND COALESCE(TRIM(b.respuesta),'') <> '' ");

        if (f1Preg > 0) {
            sql.append(" AND EXISTS (SELECT 1 FROM respuestas f1 WHERE ").append(claveEnvio("f1"))
               .append(" = ").append(claveEnvio("a"))
               .append(" AND f1.pregunta_id = ? AND f1.respuesta = ?)");
        }
        // Filtro 2 (opcional)
        if (f2Preg > 0) {
            sql.append(" AND EXISTS (SELECT 1 FROM respuestas f2 WHERE ").append(claveEnvio("f2"))
               .append(" = ").append(claveEnvio("a"))
               .append(" AND f2.pregunta_id = ? AND f2.respuesta = ?)");
        }

        sql.append(" GROUP BY a.respuesta, b.respuesta ORDER BY a.respuesta, b.respuesta");

        try (Connection conn = Database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql.toString())) {
            int i = 1;
            stmt.setInt(i++, x);
            stmt.setInt(i++, y);
            if (f1Preg > 0) { stmt.setInt(i++, f1Preg); stmt.setString(i++, f1Val); }
            if (f2Preg > 0) { stmt.setInt(i++, f2Preg); stmt.setString(i++, f2Val); }

            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    CeldaCruce c = new CeldaCruce();
                    c.setValorX(rs.getString("x"));
                    c.setValorY(rs.getString("y"));
                    c.setTotal(rs.getInt("total"));
                    lista.add(c);
                }
            }
        }
        return lista;
    }

    // REPORTE DE DESEMPLEO Y BARRERAS
    public static List<ConteoRespuesta> contarRespuestas(int... preguntas) throws SQLException {
        List<ConteoRespuesta> lista = new ArrayList<>();
        if (preguntas == null || preguntas.length == 0) return lista;

        StringBuilder in = new StringBuilder();
        for (int i = 0; i < preguntas.length; i++) in.append(i == 0 ? "?" : ",?");

        String sql = "SELECT pregunta_id, "
                + "RTRIM(TRIM(respuesta), '.') AS respuesta, "
                + "COUNT(*) AS total, "
                + "ROUND(100.0 * COUNT(*) / SUM(COUNT(*)) OVER (PARTITION BY pregunta_id), 1) AS porcentaje "
                + "FROM respuestas "
                + "WHERE pregunta_id IN (" + in + ") AND respuesta IS NOT NULL AND TRIM(respuesta) <> '' "
                + "GROUP BY pregunta_id, RTRIM(TRIM(respuesta), '.') "
                + "ORDER BY pregunta_id, total DESC";

        try (Connection conn = Database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            for (int i = 0; i < preguntas.length; i++) stmt.setInt(i + 1, preguntas[i]);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    ConteoRespuesta c = new ConteoRespuesta();
                    c.setPreguntaId(rs.getInt("pregunta_id"));
                    c.setRespuesta(rs.getString("respuesta"));
                    c.setTotal(rs.getInt("total"));
                    c.setPorcentaje(rs.getDouble("porcentaje"));
                    lista.add(c);
                }
            }
        }
        return lista;
    }

    /** Poblacion objetivo: titulados que no trabajan o con tiempo de desempleo > 0.*/
    public static int[] contarPoblacionObjetivo() throws SQLException {
        int[] r = new int[4];
        String sql =
            "SELECT "
          + "(SELECT COUNT(DISTINCT fecha_registro) FROM respuestas WHERE encuesta_id = 1) AS total, "
          + "(SELECT COUNT(DISTINCT fecha_registro) FROM respuestas WHERE encuesta_id = 1 "
          +   "AND pregunta_id = 14 AND TRIM(respuesta) = 'Actualmente NO trabajo') AS no_trabaja, "
          + "(SELECT COUNT(DISTINCT fecha_registro) FROM respuestas WHERE encuesta_id = 1 "
          +   "AND pregunta_id = 13 AND TRIM(respuesta) ~ '^[0-9]+$' AND CAST(TRIM(respuesta) AS INT) > 0) AS con_tiempo, "
          + "(SELECT COUNT(DISTINCT fecha_registro) FROM respuestas WHERE encuesta_id = 1 AND ("
          +   "(pregunta_id = 14 AND TRIM(respuesta) = 'Actualmente NO trabajo') "
          +   "OR (pregunta_id = 13 AND TRIM(respuesta) ~ '^[0-9]+$' AND CAST(TRIM(respuesta) AS INT) > 0))) AS objetivo";
        try (Connection conn = Database.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            if (rs.next()) {
                r[0] = rs.getInt("total");
                r[1] = rs.getInt("no_trabaja");
                r[2] = rs.getInt("con_tiempo");
                r[3] = rs.getInt("objetivo");
            }
        }
        return r;
    }

    public static List<String> obtenerRespuestasTexto(int pregunta) throws SQLException {
        List<String> lista = new ArrayList<>();
        String sql = "SELECT TRIM(respuesta) AS r FROM respuestas "
                   + "WHERE pregunta_id = ? AND respuesta IS NOT NULL AND TRIM(respuesta) <> '' "
                   + "ORDER BY fecha_registro";
        try (Connection conn = Database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, pregunta);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) lista.add(rs.getString("r"));
            }
        }
        return lista;
    }

    private static final Map<String, String[]> DICCIONARIO = new LinkedHashMap<>();
    static {
        DICCIONARIO.put("IA / Machine Learning", new String[]{"ia","inteligencia artificial","machine learning","deep learning","redes neuronales","nlp","procesamiento de lenguaje natural"});
        DICCIONARIO.put("Cloud / Nube", new String[]{"cloud","nube","aws","azure","gcp","google cloud","computacion en la nube"});
        DICCIONARIO.put("Contenedores (Docker/K8s)", new String[]{"docker","kubernetes","k8s","contenedor","contenedores"});
        DICCIONARIO.put("Python", new String[]{"python"});
        DICCIONARIO.put("Java", new String[]{"java"});
        DICCIONARIO.put("JavaScript / Web", new String[]{"javascript","js","react","angular","vue","node","nodejs","html","css","frontend"});
        DICCIONARIO.put("Ciberseguridad", new String[]{"ciberseguridad","seguridad informatica","seguridad","hacking","pentesting","iso 27001","owasp"});
        DICCIONARIO.put("Base de Datos / SQL", new String[]{"base de datos","bases de datos","sql","postgres","postgresql","mysql","mongodb","oracle","sql server","nosql"});
        DICCIONARIO.put("DevOps / Git", new String[]{"devops","git","github","gitlab","ci cd","jenkins","integracion continua"});
        DICCIONARIO.put("Big Data / Analitica", new String[]{"big data","analitica","business intelligence","power bi","tableau","etl","data warehouse","analisis de datos"});
        DICCIONARIO.put("Metodologias agiles", new String[]{"scrum","agil","agile","kanban"});
        DICCIONARIO.put("APIs / Microservicios", new String[]{"api","apis","rest","microservicios","microservices","soap"});
        DICCIONARIO.put("Desarrollo Movil", new String[]{"movil","android","ios","flutter","react native","swift","kotlin"});
        DICCIONARIO.put("Redes", new String[]{"redes","networking","cisco","tcp ip"});
        DICCIONARIO.put("Gestion de Proyectos", new String[]{"gestion de proyectos","project management","pmp"});
        DICCIONARIO.put("Posgrado / Especializacion", new String[]{"diplomado","maestria","especialidad","posgrado","doctorado","certificacion"});
        DICCIONARIO.put("Competencias blandas", new String[]{"comunicacion","trabajo en equipo","liderazgo","puntualidad","responsabilidad","etica","proactividad","adaptabilidad","aprendizaje continuo","resolucion de problemas","pensamiento critico","creatividad"});
        DICCIONARIO.put("Experiencia practica", new String[]{"experiencia","practica","pasantia","experiencia laboral"});
    }

    private static String normalizar(String s) {
        return CalculadoraBrechas.normalizar(s);
    }

    /** Cuenta en cuantas respuestas de una pregunta aparece cada grupo de palabras clave. */
    public static List<ConteoPalabra> contarPalabrasClave(int pregunta) throws SQLException {
        return CalculadoraBrechas.contarPalabrasClave(DICCIONARIO, obtenerRespuestasTexto(pregunta));
    }

    //  EVALUACION DE BRECHAS Y COMPETENCIAS
    private static String claveEnvio(String alias) {
        return "COALESCE(" + alias + ".envio_id::text, " + alias + ".encuesta_id::text || '|' || " + alias + ".fecha_registro::text)";
    }

    private static double porcentaje(int parte, int total) {
        return CalculadoraBrechas.porcentaje(parte, total);
    }

    private static double redondear1(double v) {
        return CalculadoraBrechas.redondear1(v);
    }

    /** Los delimitadores reales son ';' y ','; las comas dentro de paréntesis no separan. */
    private static List<String> separarOpciones(String texto) {
        return CalculadoraBrechas.separarOpciones(texto);
    }

    private static final String[] ETIQUETAS_LIKERT = CalculadoraBrechas.ETIQUETAS_LIKERT;

    private static int valorLikert(String etiqueta) {
        return CalculadoraBrechas.valorLikert(etiqueta);
    }

    private static ConteoRespuesta nuevoConteo(int pregunta, String respuesta, int total, int denominador) {
        return CalculadoraBrechas.nuevoConteo(pregunta, respuesta, total, denominador);
    }

    /** Media, desviación poblacional y distribución de una escala Likert de 4 puntos. */
    public static IndicadorEscala escalaIndicador(int pregunta, String etiqueta) throws SQLException {
        List<String> respuestas = new ArrayList<>();
        String sql = "SELECT TRIM(respuesta) AS r FROM respuestas "
                   + "WHERE pregunta_id = ? AND respuesta IS NOT NULL AND TRIM(respuesta) <> ''";
        try (Connection conn = Database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, pregunta);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) respuestas.add(rs.getString("r"));
            }
        }
        return CalculadoraBrechas.indicador(pregunta, etiqueta, respuestas);
    }

    public static List<ConteoRespuesta> asignaturasFrecuencia(int pregunta) throws SQLException {
        return CalculadoraBrechas.frecuenciasAsignaturas(pregunta, obtenerRespuestasTexto(pregunta));
    }

    /** Cruce entre una pregunta multiselección (asignaturas) y una pregunta simple. */
    public static List<CeldaCruce> cruceAsignaturaVariable(int pAsignatura, int pVariable) throws SQLException {
        Map<String, Map<String, Integer>> mapa = new LinkedHashMap<>();
        String sql = "SELECT a.respuesta AS asignaturas, TRIM(b.respuesta) AS variable "
                   + "FROM respuestas a JOIN respuestas b ON " + claveEnvio("b") + " = " + claveEnvio("a") + " "
                   + "WHERE a.pregunta_id = ? AND b.pregunta_id = ? "
                   + "AND COALESCE(TRIM(a.respuesta),'') <> '' AND COALESCE(TRIM(b.respuesta),'') <> ''";
        try (Connection conn = Database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, pAsignatura);
            stmt.setInt(2, pVariable);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    for (CeldaCruce c : CalculadoraBrechas.cruceAsignaturaVariable(
                            rs.getString("asignaturas"), rs.getString("variable"))) {
                        mapa.computeIfAbsent(c.getValorX(), k -> new LinkedHashMap<>())
                                .merge(c.getValorY(), c.getTotal(), Integer::sum);
                    }
                }
            }
        }
        List<CeldaCruce> lista = new ArrayList<>();
        for (Map.Entry<String, Map<String, Integer>> fila : mapa.entrySet())
            for (Map.Entry<String, Integer> col : fila.getValue().entrySet()) {
                CeldaCruce c = new CeldaCruce();
                c.setValorX(fila.getKey());
                c.setValorY(col.getKey());
                c.setTotal(col.getValue());
                lista.add(c);
            }
        return lista;
    }

    public static int contarEnvios(int... preguntas) throws SQLException {
        if (preguntas == null || preguntas.length == 0) return 0;
        StringBuilder in = new StringBuilder();
        for (int i = 0; i < preguntas.length; i++) in.append(i == 0 ? "?" : ",?");
        String sql = "SELECT COUNT(DISTINCT " + claveEnvio("r") + ") FROM respuestas r "
                   + "WHERE r.pregunta_id IN (" + in + ") AND r.respuesta IS NOT NULL AND TRIM(r.respuesta) <> ''";
        try (Connection conn = Database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            for (int i = 0; i < preguntas.length; i++) stmt.setInt(i + 1, preguntas[i]);
            try (ResultSet rs = stmt.executeQuery()) { if (rs.next()) return rs.getInt(1); }
        }
        return 0;
    }

    /** Asignaturas del titulado que se corresponden con cada area del diccionario. */
        private static final Map<String, String[]> ASIG_POR_AREA = new LinkedHashMap<>();
        static {
            ASIG_POR_AREA.put("IA / Machine Learning", new String[]{"Inteligencia Artificial"});
            ASIG_POR_AREA.put("Base de Datos / SQL", new String[]{"Base de Datos", "Sistemas de Base de Datos"});
            ASIG_POR_AREA.put("Redes", new String[]{"Redes de Computadora", "Tecnologia Redes Avanzadas"});
            ASIG_POR_AREA.put("Gestion de Proyectos", new String[]{"Planificación de Proyectos y Gestión", "Gestion"});
            ASIG_POR_AREA.put("Competencias blandas", new String[]{"Liderazgo", "Trabajo en equipo", "Comunicacion"});
            ASIG_POR_AREA.put("Ciberseguridad", new String[]{"Seguridad", "Ciberseguridad", "Seguridad Informatica"});
            ASIG_POR_AREA.put("Cloud / Nube", new String[]{"Cloud", "Nube", "Computacion en la Nube"});
            ASIG_POR_AREA.put("DevOps / Git", new String[]{"DevOps", "Git", "Taller de Software"});
            ASIG_POR_AREA.put("Big Data / Analitica", new String[]{"Big Data", "Data", "Analitica"});
            ASIG_POR_AREA.put("Contenedores (Docker/K8s)", new String[]{"Docker", "Kubernetes", "Contenedores"});
        }

    // Radar de brechas:
    public static List<DimensionRadar> radarBrechas() throws SQLException {
        // Estado Objetivo: agrupar textos del empleador por envío
        Map<String, List<String>> porEmpleador = new LinkedHashMap<>();
        String sqlE = "SELECT " + claveEnvio("r") + " AS k, TRIM(r.respuesta) AS resp FROM respuestas r "
                    + "WHERE r.pregunta_id IN (59,60,61) AND r.respuesta IS NOT NULL AND TRIM(r.respuesta) <> ''";
        try (Connection conn = Database.getConnection();
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sqlE)) {
            while (rs.next())
                porEmpleador.computeIfAbsent(rs.getString("k"), k -> new ArrayList<>()).add(rs.getString("resp"));
        }

        // Estado Actual: asignaturas de ventaja por titulado
        Map<String, List<String>> porTitulado = new LinkedHashMap<>();
        String sqlT = "SELECT " + claveEnvio("r") + " AS k, TRIM(r.respuesta) AS resp FROM respuestas r "
                    + "WHERE r.pregunta_id = 42 AND r.respuesta IS NOT NULL AND TRIM(r.respuesta) <> ''";
        try (Connection conn = Database.getConnection();
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sqlT)) {
            while (rs.next())
                porTitulado.computeIfAbsent(rs.getString("k"), k -> new ArrayList<>()).add(rs.getString("resp"));
        }

        return CalculadoraBrechas.radar(DICCIONARIO, ASIG_POR_AREA, porEmpleador, porTitulado);
    }

    public static List<AreaEmpleabilidad> analisisEmpleabilidad() throws SQLException {
        List<AreaEmpleabilidad> resultado = new ArrayList<>();

        // 1. Contar interés de titulados en las 5 áreas cerradas oficiales (N = 155)
        Map<String, Integer> tituladosMap = new LinkedHashMap<>();
        tituladosMap.put("IA", 0);
        tituladosMap.put("Ingenieria de Software", 0);
        tituladosMap.put("Redes de Datos y Seguridad", 0);
        tituladosMap.put("Base de Datos", 0);
        tituladosMap.put("Robótica", 0);

        int totalTitulados = 0;
        String sqlTit = "SELECT TRIM(respuesta) AS area, COUNT(*) AS total "
                      + "FROM respuestas "
                      + "WHERE pregunta_id = 9 AND respuesta IS NOT NULL AND TRIM(respuesta) <> '' " // <-- Verifica que 12 sea el ID de Area_Interes_Posgrado
                      + "GROUP BY TRIM(respuesta)";

        try (Connection conn = Database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sqlTit);
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                String area = rs.getString("area").trim();
                int cant = rs.getInt("total");
                for (String key : tituladosMap.keySet()) {
                    // Comparación exacta ignorando mayúsculas y tildes en la "i"
                    String normArea = area.replace("í", "i").replace("Í", "I");
                    String normKey = key.replace("í", "i").replace("Í", "I");
                    if (normKey.equalsIgnoreCase(normArea)) {
                        tituladosMap.put(key, tituladosMap.get(key) + cant);
                        totalTitulados += cant;
                        break;
                    }
                }
            }
        }

        // 2. Clasificar respuestas abiertas de empleadores (pregunta_id = 59) en las mismas 5 áreas (N = 79)
        Map<String, Integer> empleadoresMap = new LinkedHashMap<>();
        for (String key : tituladosMap.keySet()) empleadoresMap.put(key, 0);

        int totalEmpleadores = 0;
        String sqlEmp = "SELECT LOWER(TRIM(respuesta)) AS txt "
                      + "FROM respuestas "
                      + "WHERE pregunta_id = 59 AND respuesta IS NOT NULL AND TRIM(respuesta) <> ''";

        try (Connection conn = Database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sqlEmp);
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                String txt = rs.getString("txt");
                totalEmpleadores++;

                if (txt.matches(".*(\\bia\\b|inteligencia artificial|inteligente artificial|machine learning|deep learning|agéntica|agentes|llm).*")) {
                    empleadoresMap.put("IA", empleadoresMap.get("IA") + 1);
                }
                if (txt.matches(".*(software|desarrollo|programaci|arquitectura|cloud|nube|devops|web|móvil|movil|docker|kubernetes|git|qa|pruebas|testing|ágil|scrum).*")) {
                    empleadoresMap.put("Ingenieria de Software", empleadoresMap.get("Ingenieria de Software") + 1);
                }
                if (txt.matches(".*(ciberseguridad|ciber seguridad|seguridad|redes|infraestructura|telecomunicaciones).*")) {
                    empleadoresMap.put("Redes de Datos y Seguridad", empleadoresMap.get("Redes de Datos y Seguridad") + 1);
                }
                if (txt.matches(".*(base de datos|bases de datos|sql|nosql|big data|análisis de datos|analisis de datos|ciencia de datos|data|bi\\b|analítica).*")) {
                    empleadoresMap.put("Base de Datos", empleadoresMap.get("Base de Datos") + 1);
                }
                if (txt.matches(".*(robótica|robotica|iot|internet de las cosas|embebidos|hardware).*")) {
                    empleadoresMap.put("Robótica", empleadoresMap.get("Robótica") + 1);
                }
            }
        }

        // 3. Construir objeto cruzado sin ceros artificiales
        for (String area : tituladosMap.keySet()) {
            double pctEmp = totalEmpleadores > 0 ? Math.round((empleadoresMap.get(area) * 1000.0) / totalEmpleadores) / 10.0 : 0.0;
            double pctTit = totalTitulados > 0 ? Math.round((tituladosMap.get(area) * 1000.0) / totalTitulados) / 10.0 : 0.0;
            double empPond = Math.round(((pctEmp + pctTit) / 2.0) * 10.0) / 10.0;

            AreaEmpleabilidad ae = new AreaEmpleabilidad();
            ae.setArea(area);
            ae.setDemandaEmpleador(pctEmp);
            ae.setInteresTitulados(pctTit);
            ae.setEmpleabilidad(empPond);
            resultado.add(ae);
        }

        // Ordenar de mayor a menor empleabilidad
        resultado.sort((a, b) -> Double.compare(b.getEmpleabilidad(), a.getEmpleabilidad()));
        return resultado;
    }
    
    /** Cruce categórico genérico con filtros, chi-cuadrado y promedio de frecuencias por grupo. */
    public static Map<String, Object> tablaCruceCategorico(
            int preguntaX, int preguntaY,
            Collection<String> filtrosX, Collection<String> filtrosY) throws SQLException {
        Map<String, Object> out = new LinkedHashMap<>();

        LinkedHashSet<String> permitidosX = new LinkedHashSet<>();
        if (filtrosX != null) {
            for (String valor : filtrosX) {
                if (valor != null && !valor.trim().isEmpty()) permitidosX.add(valor.trim());
            }
        }
        LinkedHashSet<String> permitidosY = new LinkedHashSet<>();
        if (filtrosY != null) {
            for (String valor : filtrosY) {
                if (valor != null && !valor.trim().isEmpty()) permitidosY.add(valor.trim());
            }
        }

        List<String> categoriasX = new ArrayList<>();
        List<String> categoriasY = new ArrayList<>();
        Map<String, Integer> observadas = new LinkedHashMap<>();

        String sql = "SELECT TRIM(a.respuesta) AS x, TRIM(b.respuesta) AS y "
                   + "FROM respuestas a JOIN respuestas b ON "
                   + claveEnvio("b") + " = " + claveEnvio("a") + " "
                   + "WHERE a.pregunta_id = ? AND b.pregunta_id = ? "
                   + "AND COALESCE(TRIM(a.respuesta),'') <> '' "
                   + "AND COALESCE(TRIM(b.respuesta),'') <> ''";

        try (Connection conn = Database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, preguntaX);
            stmt.setInt(2, preguntaY);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String x = rs.getString("x");
                    String y = rs.getString("y");
                    if (!categoriasX.contains(x)) categoriasX.add(x);
                    if (!categoriasY.contains(y)) categoriasY.add(y);
                    if (!permitidosX.isEmpty() && !permitidosX.contains(x)) continue;
                    if (!permitidosY.isEmpty() && !permitidosY.contains(y)) continue;
                    observadas.merge(x + "||" + y, 1, Integer::sum);
                }
            }
        }

        List<String> filas = new ArrayList<>();
        for (String x : categoriasX) {
            if (permitidosX.isEmpty() || permitidosX.contains(x)) filas.add(x);
        }
        List<String> columnas = new ArrayList<>();
        for (String y : categoriasY) {
            if (permitidosY.isEmpty() || permitidosY.contains(y)) columnas.add(y);
        }

        Map<String, Integer> totalesFilas = new LinkedHashMap<>();
        Map<String, Integer> totalesCols = new LinkedHashMap<>();
        for (String fila : filas) totalesFilas.put(fila, 0);
        for (String col : columnas) totalesCols.put(col, 0);

        List<Map<String, Object>> celdas = new ArrayList<>();
        for (String fila : filas) {
            for (String col : columnas) {
                int valor = observadas.getOrDefault(fila + "||" + col, 0);

                Map<String, Object> celda = new LinkedHashMap<>();
                celda.put("valorX", fila);
                celda.put("valorY", col);
                celda.put("total", valor);
                celdas.add(celda);

                totalesFilas.merge(fila, valor, Integer::sum);
                totalesCols.merge(col, valor, Integer::sum);
            }
        }

        double n = 0.0;
        for (int v : totalesFilas.values()) n += v;

        ResultadoChi2 rchi = new ResultadoChi2();
        int gl = Math.max(0, (filas.size() - 1) * (columnas.size() - 1));
        rchi.setGradosLibertad(gl);

        if (n == 0 || filas.size() < 2 || columnas.size() < 2) {
            rchi.setChiCuadrado(0.0);
            rchi.setValorP(1.0);
            rchi.setIndependiente(true);
            rchi.setInterpretacion("Sin datos suficientes para aplicar la prueba chi-cuadrada "
                    + "(N = " + (int) n + " o menos de dos categorías por eje).");
        } else {
            double chi2 = 0.0;
            int esperadasBajas = 0;
            int totalEsperadas = filas.size() * columnas.size();
            for (String fila : filas) {
                for (String col : columnas) {
                    double esperada = (totalesFilas.get(fila) * (double) totalesCols.get(col)) / n;
                    if (esperada < 5) esperadasBajas++;
                    if (esperada > 0) {
                        double observada = observadas.getOrDefault(fila + "||" + col, 0);
                        chi2 += Math.pow(observada - esperada, 2) / esperada;
                    }
                }
            }
            double p = chi2PValue(chi2, gl);
            rchi.setChiCuadrado(Math.round(chi2 * 1000.0) / 1000.0);
            rchi.setValorP(p);
            rchi.setIndependiente(p >= 0.05);
            String interpretacion = interpretarChi2(chi2, gl, p);
            if (esperadasBajas > totalEsperadas * 0.20) {
                interpretacion += " Advertencia: " + esperadasBajas + " de "
                        + totalEsperadas + " frecuencias esperadas son menores a 5.";
            }
            rchi.setInterpretacion(interpretacion);
        }

        Map<String, Object> promedios = new LinkedHashMap<>();
        List<Map<String, Object>> porFila = new ArrayList<>();
        for (String fila : filas) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("grupo", fila);
            item.put("total", totalesFilas.get(fila));
            item.put("categorias", columnas.size());
            item.put("promedio", columnas.isEmpty()
                    ? 0.0 : Math.round((totalesFilas.get(fila) / (double) columnas.size()) * 100.0) / 100.0);
            porFila.add(item);
        }
        List<Map<String, Object>> porColumna = new ArrayList<>();
        for (String col : columnas) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("grupo", col);
            item.put("total", totalesCols.get(col));
            item.put("categorias", filas.size());
            item.put("promedio", filas.isEmpty()
                    ? 0.0 : Math.round((totalesCols.get(col) / (double) filas.size()) * 100.0) / 100.0);
            porColumna.add(item);
        }
        promedios.put("porFila", porFila);
        promedios.put("porColumna", porColumna);

        out.put("filas", filas);
        out.put("columnas", columnas);
        out.put("categoriasX", categoriasX);
        out.put("categoriasY", categoriasY);
        out.put("conteoFilas", totalesFilas);
        out.put("conteoCols", totalesCols);
        out.put("celdas", celdas);
        out.put("tieneDatos", !celdas.isEmpty() && n > 0);
        out.put("totalN", (int) n);
        out.put("chi2", rchi);
        out.put("promedioPorGrupo", promedios);
        out.put("filtroX", permitidosX.isEmpty() ? "Todas" : String.join(", ", permitidosX));
        out.put("filtroY", permitidosY.isEmpty() ? "Todas" : String.join(", ", permitidosY));
        return out;
    }

    // CHI-CUADRADO 
    private static double logGamma(double x) {
        double[] cof = {76.18009172947146, -86.50532032941677, 24.01409824083091,
                        -1.231739572450155, 0.1208650973866179e-2, -0.5395239384953e-5};
        double ser = 1.000000000190015;
        double xx = x;
        double y = x;
        double tmp = xx + 5.5;
        tmp -= (xx + 0.5) * Math.log(tmp);
        for (int j = 0; j < 6; j++) {
            ser += cof[j] / (++y);
        }
        return -tmp + Math.log(2.5066282746310005 * ser / xx);
    }

    private static double gammaQ(double s, double x) {
        if (x < 0.0) return 1.0;
        if (x == 0.0) return 1.0;
        double igamma = regularizedLowerIncompleteGamma(s, x);
        return 1.0 - igamma;
    }

    // Aproximación para Gamma regularizada incompleta inferior P(s,x)
    private static double regularizedLowerIncompleteGamma(double s, double x) {
        if (x <= 0.0) return 0.0;
        if (x < s + 1.0) {
            double ap = s;
            double sum = 1.0 / s;
            double del = sum;
            for (int n = 1; n < 1000; n++) {
                ap += 1.0;
                del *= x / ap;
                sum += del;
                if (Math.abs(del) < Math.abs(sum) * 1e-12) break;
            }
            return sum * Math.exp(-x + s * Math.log(x) - logGamma(s));
        } else {
            // Continuación fraccional
            double a0 = 1.0;
            double a1 = x;
            double b0 = 0.0;
            double b1 = 1.0;
            double fac = 1.0;
            double g = b1;
            for (int n = 1; n < 1000; n++) {
                double an = n - s;
                double ana = an * a0 + x * a1;
                double anb = an * b0 + x * b1;
                a0 = a1; a1 = ana;
                b0 = b1; b1 = anb;
                if (Math.abs(a1) > 1e-30) {
                    fac = 1.0 / a1;
                    g = b1 * fac;
                    if (Math.abs(fac * (b1 - g * a1)) < 1e-12) break;
                }
            }
            return 1.0 - Math.exp(-x + s * Math.log(x) - logGamma(s)) * g;
        }
    }

    private static double chi2PValue(double chi2, int df) {
        if (df <= 0) return 1.0;
        if (chi2 <= 0.0) return 1.0;
        double p = gammaQ(df / 2.0, chi2 / 2.0);
        if (p < 0.0) p = 0.0;
        if (p > 1.0) p = 1.0;
        return Math.round(p * 1000.0) / 1000.0;
    }

    private static String interpretarChi2(double chi2, int df, double p) {
        if (df <= 0) return "Sin grados de libertad. No es posible aplicar Chi-cuadrado.";
        StringBuilder sb = new StringBuilder();
        sb.append("Chi-cuadrado (χ²)=").append(String.format("%.3f", chi2))
          .append(", gl=" + df + ", p=" + p);
        if (p < 0.05) {
            sb.append(" (p < 0.05). Se rechaza la hipótesis nula de independencia. Existe asociación significativa entre nivel de posgrado deseado y fuente de financiamiento.");
        } else {
            sb.append(" (p >= 0.05). No se rechaza la hipótesis nula de independencia. No hay evidencia suficiente de asociación significativa entre ambas variables.");
        }
        sb.append(" Nivel de confianza aproximado 95%.");
        return sb.toString();
    }

    /**Formación continua: áreas de interés de posgrado tomadas directamente de.*/
    public static List<AreaInteresPosgrado> areasInteresPosgrado() throws SQLException {
        List<String> respuestas = obtenerRespuestasTexto(9);
        Map<String, Integer> conteo = new LinkedHashMap<>();
        for (String r : respuestas) {
            String t = r == null ? "" : r.trim();
            if (!t.isEmpty()) conteo.merge(t, 1, Integer::sum);
        }
        int total = respuestas.size();
        if (total == 0) return new ArrayList<>();

        List<AreaInteresPosgrado> lista = new ArrayList<>();
        for (Map.Entry<String, Integer> e : conteo.entrySet()) {
            lista.add(new AreaInteresPosgrado(e.getKey(), e.getValue(), porcentaje(e.getValue(), total)));
        }
        lista.sort((a, b) -> Integer.compare(b.getN(), a.getN()));
        return lista;
    }

        /** Niveles/tipos de posgrado (titulados)*/
    public static List<ConteoRespuesta> nivelesFormacionDeseados() throws SQLException {
        List<ConteoRespuesta> lista = contarRespuestas(4);
        lista.sort((a, b) -> Integer.compare(b.getTotal(), a.getTotal()));
        return lista;
    }

    /** Retorna true si la suma de los 2 principales >= 70% (alerta de concentración crítica). */
    public static boolean alertaConcentracionCritica(List<AreaInteresPosgrado> areas) {
        if (areas == null || areas.size() < 2) return false;
        double sumaTop2 = areas.get(0).getPorcentaje() + areas.get(1).getPorcentaje();
        return sumaTop2 >= 70.0;
    }

    /** Tabla de contingencia: Nivel/Tipo de posgrado × Fuente de financiamiento.
     *  Calcula Chi-cuadrado, gl, valor p e interpretación con diagnóstico de la Regla de Cochran.
     *  Usa todas las fuentes de financiamiento registradas. */
    public static Map<String, Object> tablaFinanciamiento() throws SQLException {
        return tablaFinanciamiento(null);
    }

    /** Variante filtrable por categorías de fuente de financiamiento (pregunta 6).
     *  Si {@code fuentes} es null o vacío, conserva el comportamiento original. */
    public static Map<String, Object> tablaFinanciamiento(Collection<String> fuentes) throws SQLException {
        Map<String, Object> out = new LinkedHashMap<>();

        List<String> filtroFuentes = new ArrayList<>();
        if (fuentes != null) {
            LinkedHashSet<String> vistas = new LinkedHashSet<>();
            for (String fuente : fuentes) {
                if (fuente != null && !fuente.trim().isEmpty()) vistas.add(fuente.trim());
            }
            filtroFuentes.addAll(vistas);
        }

        // Pares (nivel, financiamiento) enlazados por envío
        String sql = "SELECT TRIM(a.respuesta) AS nivel, TRIM(b.respuesta) AS financiamiento "
                   + "FROM respuestas a JOIN respuestas b ON " + claveEnvio("b") + " = " + claveEnvio("a") + " "
                   + "WHERE a.pregunta_id = 4 AND b.pregunta_id = 6 "
                   + "AND COALESCE(TRIM(a.respuesta),'') <> '' AND COALESCE(TRIM(b.respuesta),'') <> ''";
        if (!filtroFuentes.isEmpty()) {
            sql += " AND TRIM(b.respuesta) IN ("
                 + String.join(",", java.util.Collections.nCopies(filtroFuentes.size(), "?")) + ")";
        }

        List<String[]> pares = new ArrayList<>();
        try (Connection conn = Database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            for (int i = 0; i < filtroFuentes.size(); i++) {
                stmt.setString(i + 1, filtroFuentes.get(i));
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    pares.add(new String[]{rs.getString("nivel"), rs.getString("financiamiento")});
                }
            }
        }

        // Filas y columnas únicas. Con filtro, las fuentes solicitadas se mantienen
        // aunque no tengan respuestas, para que la matriz no cambie de ancho.
        LinkedHashSet<String> filasSet = new LinkedHashSet<>();
        LinkedHashSet<String> colsSet = new LinkedHashSet<>(filtroFuentes);
        for (String[] p : pares) {
            if (p[0] != null && !p[0].isBlank()) filasSet.add(p[0].trim());
            if (p[1] != null && !p[1].isBlank()) colsSet.add(p[1].trim());
        }
        ArrayList<String> filas = new ArrayList<>(filasSet);
        ArrayList<String> columnas = new ArrayList<>(colsSet);
        filas.sort(String::compareTo);
        columnas.sort(String::compareTo);
        LinkedHashMap<String, Integer> O = new LinkedHashMap<>();
        for (String f : filas)
            for (String c : columnas)
                O.put(f + "||" + c, 0);
        for (String[] p : pares) {
            String f = p[0] == null ? "" : p[0].trim();
            String c = p[1] == null ? "" : p[1].trim();
            String key = f + "||" + c;
            if (O.containsKey(key)) O.put(key, O.getOrDefault(key, 0) + 1);
        }

        // Totales marginales
        long[] R = new long[filas.size()];
        long[] C = new long[columnas.size()];
        long N = 0;
        for (int i = 0; i < filas.size(); i++) {
            for (int j = 0; j < columnas.size(); j++) {
                int v = O.get(filas.get(i) + "||" + columnas.get(j));
                R[i] += v; C[j] += v; N += v;
            }
        }

        // --- INICIO FIX BUG N=0 ---
        if (N == 0) {
            ResultadoChi2 rchiVacio = new ResultadoChi2();
            rchiVacio.setChiCuadrado(0.0);
            rchiVacio.setGradosLibertad(0);
            rchiVacio.setValorP(1.0);
            rchiVacio.setIndependiente(true);
            rchiVacio.setInterpretacion("Sin datos suficientes de encuestas para realizar la prueba estadística Chi-cuadrado (N = 0).");

            out.put("filas", new ArrayList<String>());
            out.put("columnas", new ArrayList<String>());
            out.put("conteoFilas", new LinkedHashMap<String, Integer>());
            out.put("conteoCols", new LinkedHashMap<String, Integer>());
            out.put("celdas", new ArrayList<CeldaCruce>());
            out.put("tieneDatos", false);
            out.put("totalN", 0);
            out.put("chi2", rchiVacio);
            return out;
        }
        // --- FIN FIX BUG N=0 ---
        
        ArrayList<CeldaCruce> celdasObs = new ArrayList<>();
        for (int i = 0; i < filas.size(); i++) {
            for (int j = 0; j < columnas.size(); j++) {
                int v = O.get(filas.get(i) + "||" + columnas.get(j));
                CeldaCruce cc = new CeldaCruce();
                cc.setValorX(filas.get(i));
                cc.setValorY(columnas.get(j));
                cc.setTotal(v);
                celdasObs.add(cc);
            }
        }

        // Cálculo de Chi-cuadrado y verificación de la Regla de Cochran
        double chi2 = 0.0;
        int celdasEsperadasBajas = 0;
        int totalCeldas = filas.size() * columnas.size();
        boolean tieneDatos = N >= 5 && filas.size() >= 2 && columnas.size() >= 2;

        if (tieneDatos) {
            for (int i = 0; i < filas.size(); i++) {
                for (int j = 0; j < columnas.size(); j++) {
                    int v = O.get(filas.get(i) + "||" + columnas.get(j));
                    double Eij = ((double) R[i] * (double) C[j]) / (double) N;
                    
                    // Conteo de celdas esperadas < 5
                    if (Eij < 5.0) {
                        celdasEsperadasBajas++;
                    }

                    if (Eij >= 1e-12) {
                        chi2 += ((double) v - Eij) * ((double) v - Eij) / Eij;
                    }
                }
            }
        }

        int df = Math.max(0, (filas.size() - 1) * (columnas.size() - 1));
        double p = 1.0;
        if (tieneDatos && df >= 1) {
            p = chi2PValue(chi2, df);
        } else {
            p = 1.0;
        }

        // Construcción de la interpretación con advertencia metodológica si no cumple Cochran
        ResultadoChi2 rchi = new ResultadoChi2();
        rchi.setChiCuadrado(Math.round(chi2 * 1000.0) / 1000.0);
        rchi.setGradosLibertad(df);
        rchi.setValorP(p);
        rchi.setIndependiente(p >= 0.05);

        String interpretacionBase = interpretarChi2(chi2, df, p);
        
        // Si más del 20% de las celdas tienen E_ij < 5, se añade la nota técnica
        double pctBajas = totalCeldas > 0 ? ((double) celdasEsperadasBajas / totalCeldas) * 100.0 : 0.0;
        if (pctBajas > 20.0) {
            interpretacionBase += String.format(" [Nota metodológica: El %.1f%% de las celdas esperadas son < 5. Se sugiere tomar los resultados con reserva o agrupar categorías].", pctBajas);
        }

        rchi.setInterpretacion(interpretacionBase);

        LinkedHashMap<String, Integer> conteoFilas = new LinkedHashMap<>();
        for (int i = 0; i < filas.size(); i++) conteoFilas.put(filas.get(i), (int) R[i]);
        LinkedHashMap<String, Integer> conteoCols = new LinkedHashMap<>();
        for (int j = 0; j < columnas.size(); j++) conteoCols.put(columnas.get(j), (int) C[j]);

        out.put("filas", filas);
        out.put("columnas", columnas);
        out.put("conteoFilas", conteoFilas);
        out.put("conteoCols", conteoCols);
        out.put("celdas", celdasObs);
        out.put("tieneDatos", celdasObs.size() > 0 && N > 0);
        out.put("totalN", (int) N);
        out.put("chi2", rchi);
        return out;
    }

    /** Cruce: formación complementaria (P3) × fuente de financiamiento del emprendimiento (P32).
     *  Usa todas las opciones de formación complementaria registradas. */
    public static Map<String, Object> tablaFormacionComplementariaFinanciamiento() throws SQLException {
        return tablaFormacionComplementariaFinanciamiento(null, null);
    }

    /** Variante filtrable por formación complementaria (P3). */
    public static Map<String, Object> tablaFormacionComplementariaFinanciamiento(
            Collection<String> formaciones) throws SQLException {
        return tablaFormacionComplementariaFinanciamiento(formaciones, null);
    }

    /** Variante filtrable por formación complementaria (P3) y/o financiamiento (P32). */
    public static Map<String, Object> tablaFormacionComplementariaFinanciamiento(
            Collection<String> formaciones, Collection<String> financiamientos) throws SQLException {
        Map<String, Object> out = new LinkedHashMap<>();

        final List<String> columnas = List.of(
                "Si, mediante préstamos bancarios",
                "Si, mediante inversores",
                "No, financiamiento propio");
        final List<String> filasPosibles = List.of("Sí", "No");

        String filtroFormacion = null;
        if (formaciones != null) {
            for (String valor : formaciones) {
                String canon = canonFormacionComplementaria(valor);
                if (canon != null) {
                    filtroFormacion = canon;
                    break;
                }
            }
        }

        LinkedHashSet<String> filtroFinanciamiento = new LinkedHashSet<>();
        if (financiamientos != null) {
            for (String valor : financiamientos) {
                String canon = canonFinanciamientoEmprendimiento(valor);
                if (canon != null) filtroFinanciamiento.add(canon);
            }
        }

        String sql = "SELECT TRIM(a.respuesta) AS formacion, TRIM(b.respuesta) AS financiamiento "
                   + "FROM respuestas a JOIN respuestas b ON " + claveEnvio("b") + " = " + claveEnvio("a") + " "
                   + "WHERE a.pregunta_id = 3 AND b.pregunta_id = 32 "
                   + "AND COALESCE(TRIM(a.respuesta),'') <> '' AND COALESCE(TRIM(b.respuesta),'') <> ''";

        List<String[]> pares = new ArrayList<>();
        try (Connection conn = Database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                pares.add(new String[]{rs.getString("formacion"), rs.getString("financiamiento")});
            }
        }

        Map<String, Integer> O = new LinkedHashMap<>();
        for (String f : filasPosibles) {
            for (String c : columnas) {
                O.put(f + "||" + c, 0);
            }
        }
        for (String[] p : pares) {
            String f = canonFormacionComplementaria(p[0]);
            String c = canonFinanciamientoEmprendimiento(p[1]);
            if (f == null || c == null) continue;
            if (filtroFormacion != null && !filtroFormacion.equals(f)) continue;
            if (!filtroFinanciamiento.isEmpty() && !filtroFinanciamiento.contains(c)) continue;
            String key = f + "||" + c;
            O.put(key, O.getOrDefault(key, 0) + 1);
        }

        List<String> filas = new ArrayList<>();
        for (String f : filasPosibles) {
            if (filtroFormacion == null || filtroFormacion.equals(f)) filas.add(f);
        }
        List<String> cols = new ArrayList<>();
        for (String c : columnas) {
            if (filtroFinanciamiento.isEmpty() || filtroFinanciamiento.contains(c)) cols.add(c);
        }

        ArrayList<CeldaCruce> celdas = new ArrayList<>();
        LinkedHashMap<String, Integer> conteoFilas = new LinkedHashMap<>();
        LinkedHashMap<String, Integer> conteoCols = new LinkedHashMap<>();
        int totalN = 0;
        for (String c : cols) conteoCols.put(c, 0);
        for (String f : filas) {
            int totalFila = 0;
            for (String c : cols) {
                int v = O.getOrDefault(f + "||" + c, 0);
                CeldaCruce cc = new CeldaCruce();
                cc.setValorX(f);
                cc.setValorY(c);
                cc.setTotal(v);
                celdas.add(cc);
                totalFila += v;
                conteoCols.put(c, conteoCols.get(c) + v);
            }
            conteoFilas.put(f, totalFila);
            totalN += totalFila;
        }

        out.put("filas", filas);
        out.put("columnas", cols);
        out.put("filasFiltro", filasPosibles);
        out.put("columnasFiltro", columnas);
        out.put("conteoFilas", conteoFilas);
        out.put("conteoCols", conteoCols);
        out.put("celdas", celdas);
        out.put("totalN", totalN);
        out.put("tieneDatos", totalN > 0 && !filas.isEmpty() && !cols.isEmpty());
        out.put("filtroFormacion", filtroFormacion == null ? "Todas" : filtroFormacion);
        out.put("filtroFinanciamiento", filtroFinanciamiento.isEmpty()
                ? "Todas" : String.join(", ", filtroFinanciamiento));
        out.put("preguntaFormacion",
                "Posterior a sus estudios de pregrado en Ingeniería en Sistemas, ¿Ha realizado o se encuentra "
              + "realizando algún programa de formación complementaria? (Opción única)");
        return out;
    }

    private static String canonFormacionComplementaria(String valor) {
        String n = normalizar(valor);
        if (n.isEmpty()) return null;
        if (n.startsWith("si")) return "Sí";
        if (n.startsWith("no")) return "No";
        return null;
    }

    private static String canonFinanciamientoEmprendimiento(String valor) {
        String n = normalizar(valor);
        if (n.isEmpty()) return null;
        if (n.contains("inversor")) return "Si, mediante inversores";
        if (n.contains("prestamo") || n.contains("banco") || n.contains("bancari")) {
            return "Si, mediante préstamos bancarios";
        }
        if (n.contains("propio") || n.startsWith("no")) return "No, financiamiento propio";
        return null;
    }

    /**
     * Cruce de 2 variables (HU 2): Nivel de Posgrado × Organización
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static List cruceNivelOrganizacion(int preguntaOrganizacionId) throws SQLException {
        List lista = new ArrayList();
        String sql = "SELECT "
                   + "  TRIM(n.respuesta) AS nivel, "
                   + "  TRIM(o.respuesta) AS organizacion, "
                   + "  COUNT(*) AS total "
                   + "FROM respuestas n "
                   + "JOIN respuestas o ON " + claveEnvio("o") + " = " + claveEnvio("n") + " "
                   + "WHERE n.pregunta_id = 4 "
                   + "  AND o.pregunta_id = ? "
                   + "  AND COALESCE(TRIM(n.respuesta),'') <> '' "
                   + "  AND COALESCE(TRIM(o.respuesta),'') <> '' "
                   + "GROUP BY TRIM(n.respuesta), TRIM(o.respuesta) "
                   + "ORDER BY total DESC, nivel ASC, organizacion ASC";

        int totalGeneral = 0;
        try (Connection conn = Database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, preguntaOrganizacionId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    int cnt = rs.getInt("total");
                    totalGeneral += cnt;
                    Map fila = new LinkedHashMap();
                    fila.put("nivel", rs.getString("nivel"));
                    fila.put("organizacion", rs.getString("organizacion"));
                    fila.put("total", cnt);
                    lista.add(fila);
                }
            }
        }

        for (Object obj : lista) {
            Map fila = (Map) obj;
            int cnt = (Integer) fila.get("total");
            fila.put("porcentaje", porcentaje(cnt, totalGeneral));
        }
        return lista;
    }
    /**
     * Cruce de 2 variables (HU 2): Área de Interés × Nivel de Posgrado
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static List cruceAreaNivel() throws SQLException {
        List lista = new ArrayList();
        String sql = "SELECT "
                   + "  TRIM(a.respuesta) AS area, "
                   + "  TRIM(n.respuesta) AS nivel, "
                   + "  COUNT(*) AS total "
                   + "FROM respuestas a "
                   + "JOIN respuestas n ON " + claveEnvio("n") + " = " + claveEnvio("a") + " "
                   + "WHERE a.pregunta_id = 9 "
                   + "  AND n.pregunta_id = 4 "
                   + "  AND COALESCE(TRIM(a.respuesta),'') <> '' "
                   + "  AND COALESCE(TRIM(n.respuesta),'') <> '' "
                   + "GROUP BY TRIM(a.respuesta), TRIM(n.respuesta) "
                   + "ORDER BY total DESC, area ASC, nivel ASC";

        int totalGeneral = 0;
        try (Connection conn = Database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    int cnt = rs.getInt("total");
                    totalGeneral += cnt;
                    Map fila = new LinkedHashMap();
                    fila.put("area", rs.getString("area"));
                    fila.put("nivel", rs.getString("nivel"));
                    fila.put("total", cnt);
                    lista.add(fila);
                }
            }
        }

        for (Object obj : lista) {
            Map fila = (Map) obj;
            int cnt = (Integer) fila.get("total");
            fila.put("porcentaje", porcentaje(cnt, totalGeneral));
        }
        return lista;
    }

    public static Map<String, Object> estadisticosAntiguedad(int preguntaId) throws SQLException {
        Map<String, Object> stats = new LinkedHashMap<>();
        String sql = "WITH datos AS ("
                + "  SELECT CAST(TRIM(respuesta) AS NUMERIC) AS val "
                + "  FROM respuestas "
                + "  WHERE pregunta_id = ? AND TRIM(respuesta) ~ '^[0-9]+(\\.[0-9]+)?$'"
                + ") "
                + "SELECT "
                + "  COUNT(*) AS n, "
                + "  ROUND(AVG(val), 2) AS media, "
                + "  ROUND(PERCENTILE_CONT(0.5) WITHIN GROUP (ORDER BY val)::NUMERIC, 2) AS mediana, "
                + "  MODE() WITHIN GROUP (ORDER BY val) AS moda, "
                + "  ROUND(STDDEV_SAMP(val), 2) AS desviacion "
                + "FROM datos";

        try (Connection conn = Database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, preguntaId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    stats.put("n", rs.getInt("n"));
                    stats.put("media", rs.getDouble("media"));
                    stats.put("mediana", rs.getDouble("mediana"));
                    stats.put("moda", rs.getDouble("moda"));
                    stats.put("desviacion", rs.getDouble("desviacion"));
                }
            }
        }
        return stats;
    }
    
}