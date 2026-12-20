package com.umss.controller;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;

import com.umss.config.Database;
import com.umss.dao.EncuestaDAO;
import com.umss.dao.ExcelImporterService;
import com.umss.model.RespuestaDTO;
import com.fasterxml.jackson.core.JsonProcessingException;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import io.javalin.http.UploadedFile;

public class EncuestaController {

    public static void listarEncuestas(Context ctx) {
        try {
            ctx.json(EncuestaDAO.obtenerEncuestas());
        } catch (Exception e) {
            ctx.status(500).result("Error al obtener encuestas: " + e.getMessage());
        }
    }

    public static void obtenerPreguntas(Context ctx) {
        try {
            int id = Integer.parseInt(ctx.pathParam("id"));
            ctx.json(EncuestaDAO.obtenerPreguntasPorEncuesta(id));
        } catch (Exception e) {
            ctx.status(500).result("Error al obtener preguntas: " + e.getMessage());
        }
    }

    public static void guardarRespuesta(Context ctx) {
        try {
            if (ctx.body() == null || ctx.body().isBlank()) {
                ctx.status(400).result("El cuerpo de la solicitud es obligatorio.");
                return;
            }
            RespuestaDTO dto = ctx.bodyAsClass(RespuestaDTO.class);
            EncuestaDAO.guardarRespuestas(dto);
            ctx.status(201).result("Respuestas guardadas exitosamente");
        } catch (BadRequestResponse e) {
            ctx.status(400).result("El contenido de la solicitud no es un JSON válido.");
        } catch (IllegalArgumentException e) {
            ctx.status(400).result(e.getMessage());
        } catch (SQLException e) {
            // No se expone el detalle técnico de la base de datos al cliente.
            e.printStackTrace();
            ctx.status(500).result("No se pudieron guardar las respuestas. Intente nuevamente.");
        } catch (Exception e) {
            if (e instanceof JsonProcessingException) {
                ctx.status(400).result("El contenido de la solicitud no es un JSON válido.");
                return;
            }
            e.printStackTrace();
            ctx.status(500).result("Ocurrió un error inesperado al guardar las respuestas.");
        }
    }

    public static void importarExcel(Context ctx) {
        ejecutarImportacion(ctx, 1);
    }

    public static void importarExcelEmpleadores(Context ctx) {
        ejecutarImportacion(ctx, 2);
    }

    /**
     * Sube el Excel y lo inserta directamente en la base de datos.
     * encuesta_id por defecto: 1 = titulados, 2 = empleadores.
     */
    private static void ejecutarImportacion(Context ctx, int encuestaPorDefecto) {
        UploadedFile file = ctx.uploadedFile("archivoExcel");
        int encuestaId = ctx.queryParamAsClass("encuesta_id", Integer.class).getOrDefault(encuestaPorDefecto);
        ctx.contentType("application/json; charset=utf-8");

        if (file == null) {
            ctx.status(400).json(Map.of("status", "error", "mensaje", "No se adjuntó ningún archivo."));
            return;
        }

        try (Connection conn = Database.getConnection()) {
            ExcelImporterService service = new ExcelImporterService();
            ExcelImporterService.Resultado r = service.importar(file.content(), encuestaId, conn);

            boolean soloDuplicados = r.encuestas == 0 && r.duplicadas > 0 && r.rechazadas == 0;
            boolean conRechazos = r.rechazadas > 0;
            String mensaje = soloDuplicados
                    ? "No se insertaron datos nuevos: " + r.duplicadas
                      + " fila(s) ya existían en la base de datos (archivo duplicado)."
                    : "Importación completada: " + r.mensaje();

            String status = "success";
            if (soloDuplicados || conRechazos) status = "warning";
            if (r.encuestas == 0 && r.rechazadas > 0) status = "warning";

            java.util.Map<String, Object> payload = new java.util.LinkedHashMap<>();
            payload.put("status", status);
            payload.put("mensaje", mensaje);
            payload.put("encuestas", r.encuestas);
            payload.put("respuestas", r.respuestas);
            payload.put("duplicadas", r.duplicadas);
            payload.put("rechazadas", r.rechazadas);
            payload.put("detallesRechazo", r.detallesRechazo);
            ctx.json(payload);
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of(
                "status", "error",
                "mensaje", e.getMessage()
            ));
        } catch (Exception e) {
            e.printStackTrace();
            ctx.status(500).json(Map.of(
                "status", "error",
                "mensaje", "Error al importar el archivo: " + e.getMessage()
            ));
        }
    }
}