package com.umss.dao;

import com.umss.model.CeldaCruce;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CP-FINC: cruce P3 (formación complementaria) × P32 (financiamiento del emprendimiento). */
class FinanciamientoComplementariaTest {

    private static final String PRESTAMOS = "Si, mediante préstamos bancarios";
    private static final String INVERSORES = "Si, mediante inversores";
    private static final String PROPIO = "No, financiamiento propio";

    private void requerirBaseDeDatos() {
        Assumptions.assumeTrue(
            System.getenv("DB_URL") != null && !System.getenv("DB_URL").isBlank()
                && System.getenv("DB_USER") != null && !System.getenv("DB_USER").isBlank()
                && System.getenv("DB_PASSWORD") != null && !System.getenv("DB_PASSWORD").isBlank(),
            "Sin credenciales de base de datos: se omite la prueba con datos reales"
        );
    }

    @SuppressWarnings("unchecked")
    private static int celda(Map<String, Object> tabla, String fila, String columna) {
        return ((List<CeldaCruce>) tabla.get("celdas")).stream()
            .filter(c -> fila.equals(c.getValorX()) && columna.equals(c.getValorY()))
            .mapToInt(CeldaCruce::getTotal)
            .sum();
    }

    @Test
    @DisplayName("Sin filtro: categorías solicitadas, dos filas y total general correcto")
    void sinFiltroIncluyeCategoriasSolicitadas() throws Exception {
        requerirBaseDeDatos();

        Map<String, Object> tabla = EncuestaDAO.tablaFormacionComplementariaFinanciamiento();

        assertEquals(List.of("Sí", "No"), tabla.get("filas"));
        assertEquals(List.of(PRESTAMOS, INVERSORES, PROPIO), tabla.get("columnas"));
        assertEquals(19, tabla.get("totalN"));
        assertEquals(2, celda(tabla, "Sí", PRESTAMOS));
        assertEquals(2, celda(tabla, "Sí", INVERSORES));
        assertEquals(9, celda(tabla, "Sí", PROPIO));
        assertEquals(0, celda(tabla, "No", PRESTAMOS));
        assertEquals(1, celda(tabla, "No", INVERSORES));
        assertEquals(5, celda(tabla, "No", PROPIO));
        assertTrue((Boolean) tabla.get("tieneDatos"));
    }

    @Test
    @DisplayName("Filtro Sí: conserva solo esa fila y recalcula totales")
    void filtroSiConservaSoloFormacionSi() throws Exception {
        requerirBaseDeDatos();

        Map<String, Object> tabla = EncuestaDAO.tablaFormacionComplementariaFinanciamiento(List.of("Sí"));

        assertEquals(List.of("Sí"), tabla.get("filas"));
        assertEquals(13, tabla.get("totalN"));
        assertEquals(2, ((Map<?, ?>) tabla.get("conteoCols")).get(PRESTAMOS));
        assertEquals(2, ((Map<?, ?>) tabla.get("conteoCols")).get(INVERSORES));
        assertEquals(9, ((Map<?, ?>) tabla.get("conteoCols")).get(PROPIO));
        assertFalse(((Map<?, ?>) tabla.get("conteoFilas")).containsKey("No"));
    }

    @Test
    @DisplayName("Filtro No: conserva solo esa fila y recalcula totales")
    void filtroNoConservaSoloFormacionNo() throws Exception {
        requerirBaseDeDatos();

        Map<String, Object> tabla = EncuestaDAO.tablaFormacionComplementariaFinanciamiento(List.of("No"));

        assertEquals(List.of("No"), tabla.get("filas"));
        assertEquals(6, tabla.get("totalN"));
        assertEquals(0, ((Map<?, ?>) tabla.get("conteoCols")).get(PRESTAMOS));
        assertEquals(1, ((Map<?, ?>) tabla.get("conteoCols")).get(INVERSORES));
        assertEquals(5, ((Map<?, ?>) tabla.get("conteoCols")).get(PROPIO));
        assertFalse(((Map<?, ?>) tabla.get("conteoFilas")).containsKey("Sí"));
    }

    @Test
    @DisplayName("Filtro por categoría de financiamiento: conserva solo la columna solicitada")
    void filtroPorCategoriaDeFinanciamiento() throws Exception {
        requerirBaseDeDatos();

        Map<String, Object> tabla =
                EncuestaDAO.tablaFormacionComplementariaFinanciamiento(null, List.of(PROPIO));

        assertEquals(List.of(PROPIO), tabla.get("columnas"));
        assertEquals(List.of("Sí", "No"), tabla.get("filas"));
        assertEquals(14, tabla.get("totalN"));
        assertEquals(9, celda(tabla, "Sí", PROPIO));
        assertEquals(5, celda(tabla, "No", PROPIO));
        assertEquals(PROPIO, tabla.get("filtroFinanciamiento"));
    }

    @Test
    @DisplayName("Filtros combinados: formación Sí y préstamos bancarios")
    void filtrosCombinadosFormacionYFinanciamiento() throws Exception {
        requerirBaseDeDatos();

        Map<String, Object> tabla = EncuestaDAO.tablaFormacionComplementariaFinanciamiento(
                List.of("Sí"), List.of(PRESTAMOS));

        assertEquals(List.of("Sí"), tabla.get("filas"));
        assertEquals(List.of(PRESTAMOS), tabla.get("columnas"));
        assertEquals(2, tabla.get("totalN"));
        assertEquals(2, celda(tabla, "Sí", PRESTAMOS));
        assertEquals("Sí", tabla.get("filtroFormacion"));
        assertEquals(PRESTAMOS, tabla.get("filtroFinanciamiento"));
    }
}
