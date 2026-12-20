package com.umss.dao;

import com.umss.config.Database;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;

class RespuestasDumpTest {
    @Test
    void dump() throws Exception {
        try (Connection c = Database.getConnection()) {
            for (int p : new int[]{3, 6, 32}) {
                System.out.println("--- P" + p + " ---");
                try (PreparedStatement st = c.prepareStatement(
                        "SELECT TRIM(respuesta) r, COUNT(*) n FROM respuestas "
                      + "WHERE pregunta_id=? GROUP BY TRIM(respuesta) ORDER BY n DESC")) {
                    st.setInt(1, p);
                    try (ResultSet rs = st.executeQuery()) {
                        while (rs.next()) {
                            System.out.println("R|" + p + "|" + rs.getInt("n") + "|" + rs.getString("r"));
                        }
                    }
                }
            }
            System.out.println("--- P3 x P6 ---");
            try (PreparedStatement st = c.prepareStatement(
                    "SELECT TRIM(a.respuesta) p3, TRIM(b.respuesta) p6, COUNT(*) n "
                  + "FROM respuestas a JOIN respuestas b ON "
                  + "COALESCE(b.envio_id::text,b.encuesta_id::text||'|'||b.fecha_registro::text) = "
                  + "COALESCE(a.envio_id::text,a.encuesta_id::text||'|'||a.fecha_registro::text) "
                  + "WHERE a.pregunta_id=3 AND b.pregunta_id=6 "
                  + "GROUP BY 1,2 ORDER BY 1,2")) {
                try (ResultSet rs = st.executeQuery()) {
                    while (rs.next()) {
                        System.out.println("X|" + rs.getInt("n") + "|" + rs.getString("p3") + "|" + rs.getString("p6"));
                    }
                }
            }
        }
    }
}
