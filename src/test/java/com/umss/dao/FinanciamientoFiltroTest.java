package com.umss.dao;

import com.umss.model.CeldaCruce;
import com.umss.model.ResultadoChi2;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CP-FIN: la matriz de contingencia debe poder filtrarse por fuente de financiamiento. */
class FinanciamientoFiltroTest {

    private static final String RECURSOS_PROPIOS = "FINANCIADO CON RECURSOS PROPIOS";

    private void requerirBaseDeDatos() {
        Assumptions.assumeTrue(
            System.getenv("DB_URL") != null && !System.getenv("DB_URL").isBlank()
                && System.getenv("DB_USER") != null && !System.getenv("DB_USER").isBlank()
                && System.getenv("DB_PASSWORD") != null && !System.getenv("DB_PASSWORD").isBlank(),
            "Sin credenciales de base de datos: se omite la prueba con datos reales"
        );
    }

    @SuppressWarnings("unchecked")
    private static int sumarCeldas(Map<String, Object> tabla) {
        return ((List<CeldaCruce>) tabla.get("celdas"))
            .stream().mapToInt(CeldaCruce::getTotal).sum();
    }

    @Test
    @DisplayName("El filtro conserva solo la fuente solicitada y recalcula totales")
    void filtroPorFuenteReduceMatriz() throws Exception {
        requerirBaseDeDatos();

        Map<String, Object> completa = EncuestaDAO.tablaFinanciamiento();
        Map<String, Object> filtrada = EncuestaDAO.tablaFinanciamiento(List.of(RECURSOS_PROPIOS));

        assertEquals(List.of(RECURSOS_PROPIOS), filtrada.get("columnas"));
        assertTrue(((Map<?, ?>) filtrada.get("conteoCols")).containsKey(RECURSOS_PROPIOS));
        assertFalse(((Map<?, ?>) filtrada.get("conteoCols")).containsKey(
            "FINANCIADO PARCIALMENTE POR MEDIO DE UNA BECA"));

        int totalFiltrado = sumarCeldas(filtrada);
        assertEquals(filtrada.get("totalN"), totalFiltrado);
        assertTrue(totalFiltrado > 0);
        assertTrue(totalFiltrado < ((Number) completa.get("totalN")).intValue());
    }

    @Test
    @DisplayName("Con una sola fuente no se calcula la prueba Chi-cuadrado")
    void unaSolaFuenteNoCalculaChiCuadrado() throws Exception {
        requerirBaseDeDatos();

        Map<String, Object> filtrada = EncuestaDAO.tablaFinanciamiento(List.of(RECURSOS_PROPIOS));
        ResultadoChi2 chi = (ResultadoChi2) filtrada.get("chi2");

        assertEquals(0, chi.getGradosLibertad());
        assertEquals(1.0, chi.getValorP());
    }
}
