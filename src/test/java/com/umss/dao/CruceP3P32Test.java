package com.umss.dao;

import com.umss.config.Database;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;

class CruceP3P32Test {
    @Test
    void dump() throws Exception {
        String clave = "COALESCE(b.envio_id::text,b.encuesta_id::text||'|'||b.fecha_registro::text) = "
                     + "COALESCE(a.envio_id::text,a.encuesta_id::text||'|'||a.fecha_registro::text)";
        try (Connection c = Database.getConnection();
             PreparedStatement st = c.prepareStatement(
                 "SELECT TRIM(a.respuesta) p3, TRIM(b.respuesta) p32, COUNT(*) n "
               + "FROM respuestas a JOIN respuestas b ON " + clave + " "
               + "WHERE a.pregunta_id=3 AND b.pregunta_id=32 "
               + "GROUP BY 1,2 ORDER BY 1,2");
             ResultSet rs = st.executeQuery()) {
            while (rs.next()) {
                System.out.println("X|" + rs.getInt("n") + "|" + rs.getString("p3") + "|" + rs.getString("p32"));
            }
        }
    }
}
