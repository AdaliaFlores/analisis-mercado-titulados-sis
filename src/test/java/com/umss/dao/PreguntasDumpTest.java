package com.umss.dao;

import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;

import com.umss.config.Database;

class PreguntasDumpTest {
    @Test
    void dump() throws Exception {
        try (Connection c = Database.getConnection();
             PreparedStatement st = c.prepareStatement(
                 "SELECT id, encuesta_id, texto_pregunta FROM preguntas ORDER BY encuesta_id, id");
             ResultSet rs = st.executeQuery()) {
            while (rs.next()) {
                System.out.println("P|" + rs.getInt("encuesta_id") + "|" + rs.getInt("id") + "|"
                    + rs.getString("texto_pregunta").replace('\n', ' '));
            }
        }
    }
}
