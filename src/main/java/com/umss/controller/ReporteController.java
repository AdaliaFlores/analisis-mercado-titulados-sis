package com.umss.controller;

import com.umss.dao.EncuestaDAO;
import io.javalin.http.Context;
import com.umss.model.ConteoPalabra;
import com.umss.model.ConteoRespuesta;
import com.umss.model.IndicadorEscala;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.umss.util.CalculadoraEmprendimiento;
import com.umss.util.CalculadoraDesempleo;
import com.umss.model.AreaInteresPosgrado;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Locale;

public class ReporteController {

    private static final int ID_AREA_POSGRADO = 9;

    private static final int ID_SECTOR_TRABAJA = 16;

    public static void reporteEmprendimiento(Context ctx) {
        try {
            ctx.json(CalculadoraEmprendimiento.analisisExploratorio(
                    EncuestaDAO.obtenerRegistrosEmprendimiento()));
        } catch (Exception e) {
            RespuestaError.responder(ctx, "el reporte de emprendimiento", e);
        }
    }

    public static void reporteCruce(Context ctx) {
        try {
            int x = Integer.parseInt(ctx.queryParam("x"));
            int y = Integer.parseInt(ctx.queryParam("y"));
            String fp1 = ctx.queryParam("fp1");
            String fv1 = ctx.queryParam("fv1");
            String fp2 = ctx.queryParam("fp2");
            String fv2 = ctx.queryParam("fv2");

            if (fp1 != null && fv1 != null) {
                int p2 = (fp2 != null && fv2 != null) ? Integer.parseInt(fp2) : -1;
                ctx.json(EncuestaDAO.obtenerCruceFiltrado(x, y,
                        Integer.parseInt(fp1), fv1, p2, fv2));
            } else {
                ctx.json(EncuestaDAO.obtenerCruce(x, y));
            }
        } catch (Exception e) {
            RespuestaError.responder(ctx, "el cruce de variables", e);
        }
    }

    public static void reporteDesempleo(Context ctx) {
        try {
            List<ConteoPalabra> tendencias = EncuestaDAO.contarPalabrasClave(59);
            List<ConteoPalabra> herramientas = EncuestaDAO.contarPalabrasClave(60);
            List<ConteoPalabra> competencias = EncuestaDAO.contarPalabrasClave(61);

            List<CalculadoraDesempleo.DemandaEmpleador> demandas = List.of(
                    new CalculadoraDesempleo.DemandaEmpleador(
                            "Tendencias emergentes",
                            EncuestaDAO.obtenerRespuestasTexto(59).size(),
                            tendencias),
                    new CalculadoraDesempleo.DemandaEmpleador(
                            "Herramientas tecnológicas",
                            EncuestaDAO.obtenerRespuestasTexto(60).size(),
                            herramientas),
                    new CalculadoraDesempleo.DemandaEmpleador(
                            "Competencias fundamentales",
                            EncuestaDAO.obtenerRespuestasTexto(61).size(),
                            competencias));

            ctx.json(CalculadoraDesempleo.analisis(
                    EncuestaDAO.obtenerRegistrosDesempleo(), demandas));
        } catch (Exception e) {
            RespuestaError.responder(ctx, "el reporte de desempleo", e);
        }
    }

    public static void reporteBrechas(Context ctx) {
        try {
            Map<String, Object> r = new LinkedHashMap<>();

            r.put("totalTitulados", EncuestaDAO.contarEnvios(42));
            r.put("totalEmpleadores", EncuestaDAO.contarEnvios(59, 60, 61));

            List<IndicadorEscala> indicadores = new ArrayList<>();
            indicadores.add(EncuestaDAO.escalaIndicador(38, "Satisfacción con la formación recibida"));
            indicadores.add(EncuestaDAO.escalaIndicador(39, "Concordancia formación ↔ mercado laboral"));
            indicadores.add(EncuestaDAO.escalaIndicador(24, "Pertinencia del puesto de trabajo"));
            indicadores.add(EncuestaDAO.escalaIndicador(11, "Oferta de posgrado afín a la especialidad"));
            r.put("indicadores", indicadores);

            //Radar: Estado Objetivo (empleador) vs Estado Actual (titulado) 
            r.put("radar", EncuestaDAO.radarBrechas());

            r.put("asignaturasVentaja", EncuestaDAO.asignaturasFrecuencia(42));
            r.put("asignaturasPocaUtilidad", EncuestaDAO.asignaturasFrecuencia(44));

            //Tablas cruzadas / mapas de calor
            r.put("cruceVentajaSituacion", EncuestaDAO.cruceAsignaturaVariable(42, 14));
            r.put("crucePocaSituacion", EncuestaDAO.cruceAsignaturaVariable(44, 14));
            r.put("crucePocaRazon", EncuestaDAO.cruceAsignaturaVariable(44, 28));

            r.put("demandaTendencias", EncuestaDAO.contarPalabrasClave(59));
            r.put("demandaHerramientas", EncuestaDAO.contarPalabrasClave(60));
            r.put("demandaCompetencias", EncuestaDAO.contarPalabrasClave(61));

            // Cruces contextuales: situación laboral × vida profesional y posgrado × sector
            r.put("cruceSituacionVidaProfesional", EncuestaDAO.tablaCruceCategorico(
                    14, 12, filtroCategorias(ctx, "situacion"), filtroCategorias(ctx, "vida")));
            r.put("crucePostgradoSector", EncuestaDAO.tablaCruceCategorico(
                    ID_AREA_POSGRADO, ID_SECTOR_TRABAJA,
                    filtroCategorias(ctx, "postgrado"), filtroCategorias(ctx, "sector")));
                    
            r.put("resumenRecomendaciones", construirResumenBreve(r));
            ctx.json(r);
        } catch (Exception e) {
            RespuestaError.responder(ctx, "el reporte de brechas", e);
        }
    }

    public static void reporteEmpleabilidad(Context ctx) {
        try {
            Map<String, Object> r = new LinkedHashMap<>();

            // Áreas con mayor empleabilidad
            r.put("areasEmpleabilidad", EncuestaDAO.analisisEmpleabilidad());

            // Cargar TODAS las razones de desempleo completas (las 7 razones)
            List<ConteoRespuesta> razones = EncuestaDAO.contarRespuestas(28);
            r.put("razones", razones);
            r.put("razonesCriticas", razones);

            // Asignaturas de poca utilidad
            List<ConteoRespuesta> asignaturasPoca = EncuestaDAO.asignaturasFrecuencia(44);
            //if (asignaturasPoca.size() > 10) asignaturasPoca = asignaturasPoca.subList(0, 10);
            r.put("asignaturasPocaUtilidadTop", asignaturasPoca);

            // Rubros/sectores sin contratación prevista 
            List<ConteoRespuesta> contratacion = EncuestaDAO.contarRespuestas(55);
            r.put("contratacionEmpleador", contratacion);
            r.put("rubroEmpleador", EncuestaDAO.contarRespuestas(53));
            // Estadísticos descriptivos de antigüedad profesional (n=181)
            r.put("estadisticosAntiguedad", EncuestaDAO.estadisticosAntiguedad(12));
            ctx.json(r);
        } catch (Exception e) {
            RespuestaError.responder(ctx, "el reporte de empleabilidad", e);
        }
    }

    public static void reporteFormacionFinanciamiento(Context ctx) {
        try {
            Map<String, Object> r = new LinkedHashMap<>();

            // Formación continua
            List<AreaInteresPosgrado> areas = EncuestaDAO.areasInteresPosgrado();
            r.put("areasInteres", areas);
            r.put("alertaConcentracion", EncuestaDAO.alertaConcentracionCritica(areas));
            r.put("nivelesFormacion", EncuestaDAO.nivelesFormacionDeseados());
            r.put("cruceNivelOrg", EncuestaDAO.cruceNivelOrganizacion(10));
            r.put("cruceAreaNivel", EncuestaDAO.cruceAreaNivel());
            // Financiamiento: filtro opcional por categoría de fuente (?fuente=...)
            String fuenteParam = ctx.queryParam("fuente");
            String fuente = fuenteParam == null ? "" : fuenteParam.trim();
            boolean todasLasFuentes = fuente.isEmpty()
                    || "Todas".equalsIgnoreCase(fuente)
                    || "__TODAS__".equalsIgnoreCase(fuente);
            List<String> filtroFuentes = todasLasFuentes ? null : List.of(fuente);
            Map<String, Object> fin = EncuestaDAO.tablaFinanciamiento(filtroFuentes);
            fin.put("filtroFuente", todasLasFuentes ? "Todas" : fuente);
            r.put("financiamiento", fin);

            // Cruce P3 × P32: filtros opcionales por formación (?formacion=...)
            // y por categoría de financiamiento del emprendimiento (?financiamiento=...)
            String formacionParam = ctx.queryParam("formacion");
            String formacion = formacionParam == null ? "" : formacionParam.trim();
            boolean todasLasFormaciones = formacion.isEmpty()
                    || "Todas".equalsIgnoreCase(formacion)
                    || "Todas las opciones".equalsIgnoreCase(formacion)
                    || "__TODAS__".equalsIgnoreCase(formacion);
            List<String> filtroFormaciones = todasLasFormaciones ? null : List.of(formacion);

            String financiamientoParam = ctx.queryParam("financiamiento");
            String financiamiento = financiamientoParam == null ? "" : financiamientoParam.trim();
            boolean todosLosFinanciamientos = financiamiento.isEmpty()
                    || "Todas".equalsIgnoreCase(financiamiento)
                    || "Todas las categorías".equalsIgnoreCase(financiamiento)
                    || "__TODAS__".equalsIgnoreCase(financiamiento);
            List<String> filtroFinanciamientos = todosLosFinanciamientos ? null : List.of(financiamiento);

            Map<String, Object> finComp = EncuestaDAO.tablaFormacionComplementariaFinanciamiento(
                    filtroFormaciones, filtroFinanciamientos);
            finComp.put("filtroFormacion", todasLasFormaciones ? "Todas" : formacion);
            finComp.put("filtroFinanciamiento", todosLosFinanciamientos ? "Todas" : financiamiento);
            r.put("financiamientoComplementaria", finComp);
r.put("resumenRecomendaciones", construirResumenBreve(r));
            ctx.json(r);
        } catch (Exception e) {
            RespuestaError.responder(ctx, "el reporte de formación y financiamiento", e);
        }
    }

    private static int ordenSituacion(String v) {
        if (v == null) return 9;
        if (v.contains("NO trabajo")) return 1;
        if (v.contains("emprendimiento")) return 2;
        if (v.contains("trabajando")) return 3;
        return 9;
    }

    private static List<String> filtroCategorias(Context ctx, String nombre) {
        String valor = ctx.queryParam(nombre);
        if (valor == null) return null;
        String limpio = valor.trim();
        if (limpio.isEmpty()
                || "Todas".equalsIgnoreCase(limpio)
                || "Todas las categorías".equalsIgnoreCase(limpio)
                || "Todas las opciones".equalsIgnoreCase(limpio)
                || "__TODAS__".equalsIgnoreCase(limpio)) {
            return null;
        }
        return Collections.singletonList(limpio);
    }
    
    private static Map<String, Object> construirResumenBreve(Map<String, Object> r) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Object> filas = extraerFilas(r,0);

        List<String> hallazgos = new ArrayList<>();

        if (!filas.isEmpty()) {
            List<Object> positivas = new ArrayList<>();
            List<Object> negativas = new ArrayList<>();

            for (Object fila : filas) {
                double b = brechaDe(fila);
                if (b > 0) positivas.add(fila);
                else if (b < 0) negativas.add(fila);
            }

            positivas.sort((x, y) -> Double.compare(brechaDe(y), brechaDe(x)));
            negativas.sort((x, y) -> Double.compare(brechaDe(x), brechaDe(y)));

            Object alta = positivas.isEmpty() ? filas.get(0) : positivas.get(0);
            Object baja = negativas.isEmpty() ? filas.get(filas.size() - 1) : negativas.get(0);

            hallazgos.add("Brechas: " + nombreDe(alta) + " " + fmt(brechaDe(alta))
                    + " puntos; " + nombreDe(baja) + " " + fmt(brechaDe(baja)) + " puntos.");
        }

        hallazgos.addAll(resumenIndicadores(r));

        String kw = resumenKeyword(r);
        if (kw != null) hallazgos.add(kw);

        hallazgos.addAll(resumenCruces(r));

        out.put("hayDatos", !hallazgos.isEmpty());
        out.put("hallazgos", hallazgos);
        out.put("recomendaciones", recomendacionesBreves(filas));
        return out;
    }

    private static List<Map<String, Object>> recomendacionesBreves(List<Object> filas) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (filas.isEmpty()) return out;

        List<Object> positivas = new ArrayList<>();
        List<Object> negativas = new ArrayList<>();

        for (Object fila : filas) {
            double b = brechaDe(fila);
            if (b > 0) positivas.add(fila);
            else if (b < 0) negativas.add(fila);
        }

        positivas.sort((x, y) -> Double.compare(brechaDe(y), brechaDe(x)));
        negativas.sort((x, y) -> Double.compare(brechaDe(x), brechaDe(y)));

        Object a = positivas.isEmpty() ? filas.get(0) : positivas.get(0);
        Object b = positivas.size() > 1 ? positivas.get(1)
                 : (positivas.isEmpty() ? filas.get(filas.size() - 1) : positivas.get(0));
        Object c = negativas.isEmpty() ? filas.get(filas.size() - 1) : negativas.get(0);

        out.add(tarjeta("Currículo", a,
                "Agregar prácticas de {nombre} en las materias de pregrado.",
                "Comité Curricular / Dirección de Carrera", "primary"));

        out.add(tarjeta("Posgrado", b,
                "Crear un curso o diplomado corto de {nombre} para titulados.",
                "Posgrado FCyT", "success"));

        out.add(tarjeta("Vinculación", c,
                "Buscar empresas para aplicar {nombre} en pasantías y bolsa de trabajo.",
                "Coordinación de Pasantías / Dirección de Vinculación", "info"));

        return out;
    }

    private static List<String> resumenIndicadores(Map<String, Object> r) {
        List<String> out = new ArrayList<>();
        Map<?, ?> ind = mapa(r, "indicadores", "indicadoresEstadoActual", "indicadoresActuales");
        if (ind == null) return out;

        for (Map.Entry<?, ?> e : ind.entrySet()) {
            Double media = numero(valor(e.getValue(), "media", "promedio", "mean"));
            if (media == null) continue;

            Double n = numero(valor(e.getValue(), "n", "total", "respuestas"));
            out.add(bonito(String.valueOf(e.getKey())) + ": media " + fmt(media)
                    + (n == null ? "" : " (n=" + (long) n.doubleValue() + ")") + ".");
        }
        return out;
    }

    private static String resumenKeyword(Map<String, Object> r) {
        Object kObj = null;

        for (String c : new String[]{"palabrasClave", "palabras_clave", "keywords", "palabras"}) {
            if (r.get(c) != null) {
                kObj = r.get(c);
                break;
            }
        }

        if (kObj instanceof List) {
            for (Object x : (List<?>) kObj) {
                Object nom = valor(x, "palabra", "nombre", "termino", "keyword");
                String s = nom == null ? "" : String.valueOf(nom).toLowerCase();
                if (s.contains("ia") || s.contains("inteligencia")) {
                    kObj = x;
                    break;
                }
            }
        }

        if (!(kObj instanceof Map)) return null;

        Map<?, ?> k = (Map<?, ?>) kObj;
        Double n = numero(valor(k, "IA", "ia", "Inteligencia Artificial"));
        if (k.containsKey("IA")) n = numero(k.get("IA"));
        else if (k.containsKey("ia")) n = numero(k.get("ia"));
        if (n == null) n = numero(valor(k, "total", "n"));

        Double total = numero(valor(k, "totalEmpleadores", "nEmpleadores", "empleadores"));

        if (n == null || total == null || total == 0) return null;

        return "IA mencionada por " + (long) n.doubleValue() + " de "
                + (long) total.doubleValue() + " empleadores ("
                + fmt(n / total * 100) + "%).";
    }

    private static List<String> resumenCruces(Map<String, Object> r) {
        List<String> out = new ArrayList<>();

        for (Map.Entry<String, Object> e : r.entrySet()) {
            Object v = e.getValue();
            if (!(v instanceof Map)) continue;

            Double n = numero(valor(v, "totalN", "n", "total"));
            Object chi = valor(v, "chi2");
            if (n == null || chi == null) continue;

            Double x2 = chi instanceof Map
                    ? numero(valor(chi, "chiCuadrado", "chi2", "valor"))
                    : numero(chi);
            Double p = chi instanceof Map ? numero(valor(chi, "valorP", "p")) : null;

            String s = bonito(e.getKey()) + ": N=" + (long) n.doubleValue();
            if (x2 != null) s += ", χ²=" + fmt(x2);
            if (p != null) s += ", p=" + fmt(p);
            out.add(s + ".");
        }

        return out;
    }

    private static Map<?, ?> mapa(Map<String, Object> r, String... claves) {
        for (String c : claves) {
            Object v = r.get(c);
            if (v instanceof Map) return (Map<?, ?>) v;
        }
        return null;
    }

    private static String bonito(String key) {
        if (key == null) return "Dato";
        String k = key.toLowerCase();

        if (k.contains("situacion") && k.contains("vida")) return "Situación laboral × vida profesional";
        if (k.contains("postgrado") || k.contains("posgrado")) return "Área de posgrado × rubro";
        if (k.contains("formacion") || k.contains("financiam")) return "Formación × financiamiento";
        if ("p38".equals(k)) return "Satisfacción";
        if ("p39".equals(k)) return "Concordancia";
        if ("p24".equals(k)) return "Pertinencia";
        if ("p11".equals(k)) return "Oferta de posgrado";
        if (k.contains("satisf")) return "Satisfacción";
        if (k.contains("concord")) return "Concordancia";
        if (k.contains("pertin")) return "Pertinencia";

        return key.replaceAll("([a-z])([A-Z])", "$1 $2");
    }

    private static Map<String, Object> tarjeta(
            String area, Object fila, String accion, String responsable, String color) {

        double brecha = brechaDe(fila);
        String nombre = nombreDe(fila);

        String direccion = brecha >= 0
                ? "la demanda es mayor que el nivel actual por " + fmt(brecha) + " puntos"
                : "el nivel actual es mayor que la demanda por " + fmt(Math.abs(brecha)) + " puntos";

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("area", area);
        m.put("color", color);
        m.put("nombre", nombre);
        m.put("brecha", Math.round(brecha * 10) / 10.0);
        m.put("hallazgo", "En " + nombre + ", " + direccion + nDe(fila) + ".");
        m.put("lineamiento", accion.replace("{nombre}", nombre));
        m.put("responsable", responsable);
        return m;
    }

    private static double brechaDe(Object fila) {
        Double b = numero(valor(fila,
                "brecha", "brechaPorcentual", "porcentajeBrecha",
                "diferencia", "gap", "delta"));
        if (b != null) return b;

        Double objetivo = numero(valor(fila, "objetivo", "nivelObjetivo"));
        Double actual = numero(valor(fila, "actual", "nivelActual"));

        return (objetivo != null && actual != null) ? objetivo - actual : 0.0;
    }

    private static String nombreDe(Object fila) {
        Object v = valor(fila,
                "competencia", "nombre", "categoria", "asignatura",
                "tema", "label", "texto", "name", "titulo", "descripcion");
        return v == null || String.valueOf(v).trim().isEmpty()
                ? "Competencia"
                : String.valueOf(v).trim();
    }

    private static String nDe(Object fila) {
        Double n = numero(valor(fila,
                "n", "total", "empleadores", "titulados",
                "totalEmpleadores", "nEmpleadores"));
        if (n == null) return "";
        String valor = n % 1 == 0 ? String.valueOf((long) n.doubleValue()) : fmt(n);
        return " (n=" + valor + ")";
    }

    private static String fmt(double x) {
        return String.format(Locale.ROOT, "%.1f", x).replace('.', ',');
    }

    private static Double numero(Object x) {
        if (x == null) return null;
        if (x instanceof Number) return ((Number) x).doubleValue();

        String s = String.valueOf(x).trim()
                .replace("\u00A0", "")
                .replace(" ", "");
        if (s.isEmpty()) return null;

        if (s.indexOf(',') >= 0 && s.indexOf('.') >= 0) {
            if (s.lastIndexOf(',') > s.lastIndexOf('.')) {
                s = s.replace(".", "").replace(',', '.');
            } else {
                s = s.replace(",", "");
            }
        } else if (s.indexOf(',') >= 0) {
            s = s.replace(',', '.');
        }

        try {
            return Double.valueOf(s);
        } catch (Exception e) {
            return null;
        }
    }

    private static Object valor(Object obj, String... nombres) {
        if (obj == null) return null;

        if (obj instanceof Map) {
            Map<?, ?> mapa = (Map<?, ?>) obj;
            for (String nombre : nombres) {
                if (mapa.containsKey(nombre)) return mapa.get(nombre);
            }
        }

        for (String nombre : nombres) {
            if (nombre.isEmpty()) continue;

            String getter = "get"
                    + Character.toUpperCase(nombre.charAt(0))
                    + nombre.substring(1);

            try {
                Method m = obj.getClass().getMethod(getter);
                return m.invoke(obj);
            } catch (Exception ignored) { }

            try {
                Field f = obj.getClass().getDeclaredField(nombre);
                f.setAccessible(true);
                return f.get(obj);
            } catch (Exception ignored) { }
        }

        return null;
    }

    private static boolean esFila(Object o) {
        if (o == null || o instanceof Number || o instanceof String || o instanceof Boolean) {
            return false;
        }
        if (numero(valor(o,
                "brecha", "brechaPorcentual", "porcentajeBrecha",
                "diferencia", "gap", "delta")) != null) {
            return true;
        }
        return numero(valor(o, "objetivo", "nivelObjetivo")) != null
                && numero(valor(o, "actual", "nivelActual")) != null;
    }

    private static List<Object> extraerFilas(Object o, int profundo) {
        List<Object> out = new ArrayList<>();
        if (o == null || profundo > 4) return out;

        if (o instanceof List) {
            for (Object x : (List<?>) o) {
                if (esFila(x)) out.add(x);
                else out.addAll(extraerFilas(x, profundo + 1));
            }
            return out;
        }

        if (o instanceof Map) {
            Map<?, ?> mapa = (Map<?, ?>) o;

            String[] claves = {
                    "brechas", "tablaBrechas", "brechasCompetencias",
                    "competencias", "tabla", "datos",
                    "resultados", "data", "reporte"
            };

            for (String clave : claves) {
                Object v = mapa.get(clave);
                if (v != null) {
                    List<Object> r = extraerFilas(v, profundo + 1);
                    if (!r.isEmpty()) return r;
                }
            }

            for (Object v : mapa.values()) {
                List<Object> r = extraerFilas(v, profundo + 1);
                if (!r.isEmpty()) return r;
            }
        }

        return out;
    }
}
