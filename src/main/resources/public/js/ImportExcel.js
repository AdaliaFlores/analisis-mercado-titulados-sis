document.addEventListener('DOMContentLoaded', () => {
    const form = document.getElementById('formImportarExcel');
    const input = document.getElementById('inputExcel');
    const boton = document.getElementById('btnSubirExcel');
    const divMensaje = document.getElementById('mensajeImportacion');
    if (form) subir(form, input, boton, divMensaje, '/api/import/excel', 'Subir e Importar Titulados');
});

document.addEventListener('DOMContentLoaded', () => {
    const form = document.getElementById('formImportarEmpleadores');
    const input = document.getElementById('inputExcelEmpleadores');
    const boton = document.getElementById('btnSubirEmpleadores');
    const divMensaje = document.getElementById('mensajeImportacionEmpleadores');
    if (form) subir(form, input, boton, divMensaje, '/api/import/excel/empleadores', 'Subir e Importar Empleadores');
});

function subir(form, input, boton, divMensaje, url, etiquetaBoton) {
    form.addEventListener('submit', async (event) => {
        event.preventDefault();

        const archivo = input.files[0];
        if (!archivo) {
            mostrarMensaje(divMensaje, { status: 'error', mensaje: 'Por favor, seleccione un archivo Excel.' });
            return;
        }

        const formData = new FormData();
        formData.append('archivoExcel', archivo);

        boton.disabled = true;
        boton.innerHTML = 'Importando...';
        divMensaje.style.display = 'none';
        divMensaje.innerHTML = '';

        try {
            const response = await fetch(url, { method: 'POST', body: formData });
            const resultado = await response.json();

            if (response.ok && (resultado.status === 'success' || resultado.status === 'warning')) {
                mostrarMensaje(divMensaje, resultado);
                if (resultado.status === 'success' && Number(resultado.rechazadas || 0) === 0) form.reset();
            } else {
                mostrarMensaje(divMensaje, resultado && resultado.mensaje
                    ? resultado
                    : { status: 'error', mensaje: 'Ocurrió un error al procesar el archivo.' });
            }
        } catch (error) {
            console.error('Error al subir el archivo:', error);
            mostrarMensaje(divMensaje, { status: 'error', mensaje: 'Error de conexión con el servidor.' });
        } finally {
            boton.disabled = false;
            boton.innerHTML = etiquetaBoton;
        }
    });
}

function mostrarMensaje(div, resultado) {
    const tipo = resultado.status === 'warning' ? 'warning'
        : (resultado.status === 'success' ? 'success' : 'danger');
    div.className = 'alert alert-' + tipo + ' mt-3';
    div.innerHTML = '';
    div.style.display = 'block';

    const importadas = toNum(resultado.encuestas);
    const rechazadas = toNum(resultado.rechazadas);
    const omitidas = toNum(resultado.duplicadas); // duplicadas/omitidas por ya existir
    const detalles = Array.isArray(resultado.detallesRechazo) ? resultado.detallesRechazo : [];
    const tieneResumen = resultado.encuestas !== undefined || resultado.rechazadas !== undefined || resultado.duplicadas !== undefined;

    if (tieneResumen) {
        const resumen = document.createElement('div');
        resumen.className = 'fw-bold mb-1';
        resumen.textContent = 'Importadas: ' + importadas + ' | Rechazadas: ' + rechazadas + ' | Omitidas: ' + omitidas;
        div.appendChild(resumen);

        const msg = document.createElement('div');
        msg.className = 'small mb-0';
        msg.textContent = mensajeCorto(resultado, importadas, rechazadas, omitidas);
        div.appendChild(msg);
    } else {
        const msg = document.createElement('div');
        msg.textContent = resultado.mensaje || 'Operación finalizada.';
        div.appendChild(msg);
    }

    if (detalles.length > 0) {
        const titulo = document.createElement('div');
        titulo.className = 'mt-2 mb-1 fw-semibold';
        titulo.textContent = 'Detalle de filas rechazadas (' + detalles.length + '):';
        div.appendChild(titulo);

        const contenedor = document.createElement('div');
        contenedor.style.maxHeight = '220px';
        contenedor.style.overflowY = 'auto';
        contenedor.style.border = '1px solid rgba(0,0,0,0.1)';
        contenedor.style.borderRadius = '4px';
        contenedor.style.background = 'rgba(255,255,255,0.55)';
        contenedor.style.padding = '6px 10px';

        const lista = document.createElement('ul');
        lista.className = 'mb-0 ps-3 small';
        detalles.forEach((d) => {
            const li = document.createElement('li');
            li.style.marginBottom = '2px';
            li.textContent = formatearDetalle(d);
            lista.appendChild(li);
        });
        contenedor.appendChild(lista);
        div.appendChild(contenedor);
    }
}

function mensajeCorto(resultado, importadas, rechazadas, omitidas) {
    if (importadas === 0 && omitidas > 0 && rechazadas === 0) {
        return 'No se insertaron datos nuevos: las filas ya existían en la base de datos (archivo duplicado).';
    }
    if (importadas === 0 && rechazadas > 0) {
        return 'No se importó ninguna fila porque todas las filas con datos fueron rechazadas por validación.';
    }
    if (rechazadas > 0 || omitidas > 0) {
        return 'Importación finalizada con observaciones. Revisa el detalle de filas rechazadas.';
    }
    return 'Importación completada correctamente.';
}

function formatearDetalle(detalle) {
    if (!detalle) return '';
    const texto = String(detalle).trim();
    // Formato esperado: "fila 2, columna \"X\": motivo"
    const m = texto.match(/^fila\s+(\d+)\s*,\s*columna\s+"([\s\S]*?)"\s*:\s*([\s\S]*)$/i);
    if (m) {
        return 'Fila ' + m[1] + ' — ' + m[2] + ': ' + m[3];
    }
    return texto;
}

function toNum(v) {
    const n = Number(v);
    return Number.isFinite(n) ? n : 0;
}
