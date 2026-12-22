(function () {
  'use strict';

  const COLORES = ['#0d6efd', '#198754', '#ffc107', '#dc3545', '#6f42c1',
                   '#0dcaf0', '#fd7e14', '#20c997', '#6610f2', '#d63384'];

  let charts = [];
  let cargandoBrechas = false;

  window.cargarReporteBrechas = async function () {
    if (cargandoBrechas) return;

    const cont = document.getElementById('contenedorBrechas');
    if (!cont) return;

    cargandoBrechas = true;
    ReporteCarga.mostrarCargando(
      cont,
      'Cargando datos de brechas y competencias...',
      'warning'
    );
    charts.forEach(c => { try { c.destroy(); } catch (e) {} });
    charts = [];

    let d;
    try {
      d = await ReporteCarga.solicitarJson('/api/reportes/brechas');
    } catch (e) {
      ReporteCarga.mostrarError(cont, {
        error: e,
        alReintentar: window.cargarReporteBrechas
      });
      return;
    } finally {
      cargandoBrechas = false;
    }

    cont.innerHTML = '';

    cont.insertAdjacentHTML('beforeend', `
      <div class="col-12">
        <div class="alert alert-light border small mb-0">
          <strong class="text-warning">Marco del análisis.</strong>
          <span class="badge bg-danger-subtle text-danger-emphasis border border-danger-subtle">Estado Objetivo</span>
          = demanda del sector empleador (tendencias, herramientas y competencias).
          <span class="badge bg-primary-subtle text-primary-emphasis border border-primary-subtle">Estado Actual</span>
          = percepción del titulado (escala de acuerdo de 4 puntos y asignaturas).
          <strong>Brecha</strong> = Objetivo − Actual (valores en %).
          &nbsp;·&nbsp; Titulados: <strong>${d.totalTitulados}</strong>
          &nbsp;·&nbsp; Empleadores: <strong>${d.totalEmpleadores}</strong>
        </div>
      </div>`);

    renderIndicadores(cont, d.indicadores);
    renderRadar(cont, d.radar);
    renderAsignaturas(cont, d.asignaturasVentaja, d.asignaturasPocaUtilidad);
    renderHeatmaps(cont, d);
    renderDemanda(cont, d);
    if (typeof window.renderCrucesContextoBrechas === 'function') {
      window.renderCrucesContextoBrechas(cont, d);
    }
    renderResumen(cont, d);
  };

  //media y desviacion estandar
  function renderIndicadores(cont, indicadores) {
    if (!indicadores || !indicadores.length) return;
    cont.insertAdjacentHTML('beforeend',
      `<div class="col-12 mt-2"><h6 class="fw-bold text-warning mb-0">Indicadores estadísticos del Estado Actual (escala 1 = totalmente en desacuerdo · 4 = totalmente de acuerdo)</h6></div>`);

    indicadores.forEach(ind => {
      const pct = Math.round((ind.media / 4) * 100);
      const dist = (ind.distribucion || []).map(x =>
        `<span class="badge text-bg-light border me-1 mb-1">${escapar(x.respuesta)}: <strong>${x.total}</strong> (${x.porcentaje}%)</span>`
      ).join('');
      cont.insertAdjacentHTML('beforeend', `
        <div class="col-md-6 col-xl-3">
          <div class="card border-0 shadow-sm h-100">
            <div class="card-body">
              <div class="small text-muted">${escapar(ind.etiqueta)}</div>
              <div class="d-flex align-items-baseline gap-2 my-1">
                <span class="fs-3 fw-bold">${ind.media}</span>
                <span class="text-muted small">/ 4</span>
                <span class="badge text-bg-secondary ms-auto">n = ${ind.n}</span>
              </div>
              <div class="progress" style="height:8px"><div class="progress-bar bg-warning" style="width:${pct}%"></div></div>
              <div class="small text-muted mt-1">Desviación estándar: <strong>± ${ind.desviacion}</strong></div>
              <div class="mt-2">${dist}</div>
            </div>
          </div>
        </div>`);
    });
  }

  // Radar: Estado Objetivo vs Estado Actual
  function renderRadar(cont, radar) {
    if (!radar || !radar.length) return;

    cont.insertAdjacentHTML('beforeend', `
      <div class="col-lg-7">
        <div class="card border-0 shadow-sm h-100">
          <div class="card-body">
            <h6 class="fw-bold text-warning">Diagrama de araña · Brecha de competencias y áreas tecnológicas</h6>
            <canvas id="radarBrechas" height="240"></canvas>
          </div>
        </div>
      </div>`);

    const filas = radar.map(r => {
      const b = r.brecha;
      const cls = b > 10 ? 'text-danger' : (b < -10 ? 'text-success' : 'text-secondary');
      const signo = b > 0 ? '+' : '';
      return `<tr>
        <td class="text-start">${escapar(r.dimension)}</td>
        <td>${r.objetivo}%</td>
        <td>${r.actual}%</td>
        <td class="fw-bold ${cls}">${signo}${b}%</td>
      </tr>`;
    }).join('');

    cont.insertAdjacentHTML('beforeend', `
      <div class="col-lg-5">
        <div class="card border-0 shadow-sm h-100">
          <div class="card-body">
            <h6 class="fw-bold text-warning">Brecha cuantitativa por dimensión</h6>
            <div class="table-responsive">
              <table class="table table-sm table-bordered text-center align-middle mb-0">
                <thead class="table-light">
                  <tr><th class="text-start">Dimensión</th><th>Objetivo</th><th>Actual</th><th>Brecha</th></tr>
                </thead>
                <tbody>${filas}</tbody>
              </table>
            </div>
            <div class="small text-muted mt-2">Brecha positiva = el mercado demanda más de lo que el titulado reporta.</div>
          </div>
        </div>
      </div>`);

    charts.push(new Chart(document.getElementById('radarBrechas'), {
      type: 'radar',
      data: {
        labels: radar.map(r => r.dimension),
        datasets: [
          { label: 'Estado Objetivo (empleador)', data: radar.map(r => r.objetivo),
            borderColor: '#dc3545', backgroundColor: 'rgba(220,53,69,.20)', pointBackgroundColor: '#dc3545' },
          { label: 'Estado Actual (titulado)', data: radar.map(r => r.actual),
            borderColor: '#0d6efd', backgroundColor: 'rgba(13,110,253,.20)', pointBackgroundColor: '#0d6efd' }
        ]
      },
      options: {
        scales: { r: { beginAtZero: true, suggestedMax: 100, ticks: { callback: v => v + '%' } } },
        plugins: { tooltip: { callbacks: { label: c => c.dataset.label + ': ' + c.parsed.r + '%' } } }
      }
    }));
  }

  // Frecuencias de asignaturas (barras horizontales)
  function renderAsignaturas(cont, ventaja, poca) {
    const bloque = (id, titulo, datos, color, nota) => {
      if (!datos || !datos.length) return;
      cont.insertAdjacentHTML('beforeend', `
        <div class="col-lg-6">
          <div class="card border-0 shadow-sm h-100">
            <div class="card-body">
              <h6 class="fw-bold text-warning">${titulo}</h6>
              <canvas id="${id}" height="260"></canvas>
              <div class="small text-muted mt-2">${nota}</div>
            </div>
          </div>
        </div>`);
      charts.push(new Chart(document.getElementById(id), {
        type: 'bar',
        data: {
          labels: datos.map(x => x.respuesta),
          datasets: [{ label: '% de titulados', data: datos.map(x => x.porcentaje),
            backgroundColor: color, total: datos.map(x => x.total) }]
        },
        options: {
          indexAxis: 'y',
          scales: { x: { beginAtZero: true, max: 100, ticks: { callback: v => v + '%' } } },
          plugins: {
            legend: { display: false },
            tooltip: { callbacks: { label: c => c.parsed.x + '%  (' + c.dataset.total[c.dataIndex] + ' titulados)' } }
          }
        }
      }));
    };

    bloque('gAsigVentaja', 'Asignaturas que brindaron ventaja competitiva', ventaja, '#198754',
      'Cada titulado eligió hasta 5 asignaturas.');
    bloque('gAsigPoca', 'Asignaturas de poca utilidad profesional', poca, '#dc3545',
      'Cada titulado eligió hasta 5 asignaturas.');
  }

  // Mapas de calor (tablas cruzadas)
  function renderHeatmaps(cont, d) {
    cont.insertAdjacentHTML('beforeend',
      `<div class="col-12 mt-2"><h6 class="fw-bold text-warning mb-0">Tablas de frecuencia cruzada y mapas de calor</h6><div class="small text-muted">Conteo absoluto y porcentaje por fila, con total por asignatura.</div></div>`);

    insertarHeatmap(cont, 'Asignaturas con ventaja competitiva × situación laboral',
      d.cruceVentajaSituacion, 'col-12', 'Escala de color según el número de titulados que coinciden en la celda.');
    insertarHeatmap(cont, 'Asignaturas de poca utilidad × situación laboral',
      d.crucePocaSituacion, 'col-lg-6', 'Escala de color según el número de titulados.');
    insertarHeatmap(cont, 'Asignaturas de poca utilidad × razón de inactividad laboral',
      d.crucePocaRazon, 'col-lg-6', 'Solo titulados que declararon una razón de no trabajar.');
  }

  function insertarHeatmap(cont, titulo, celdas, colClase, nota) {
    if (!celdas || !celdas.length) {
      cont.insertAdjacentHTML('beforeend', `
        <div class="${colClase}">
          <div class="card border-0 shadow-sm"><div class="card-body">
            <h6 class="fw-bold text-warning">${titulo}</h6>
            <p class="text-muted small mb-0">Sin datos suficientes para cruzar.</p>
          </div></div>
        </div>`);
      return;
    }

    // filas (asignaturas) y columnas (variable), ordenadas por conteo total
    const totalFila = {}, totalCol = {};
    celdas.forEach(c => {
      totalFila[c.valorX] = (totalFila[c.valorX] || 0) + c.total;
      totalCol[c.valorY] = (totalCol[c.valorY] || 0) + c.total;
    });
    const filas = Object.keys(totalFila).sort((a, b) => totalFila[b] - totalFila[a]);
    const cols = Object.keys(totalCol).sort((a, b) => totalCol[b] - totalCol[a]);
    const totalTabla = celdas.reduce((s, c) => s + c.total, 0);
    const max = Math.max(1, ...celdas.map(c => c.total));

    const valor = (x, y) => {
      const c = celdas.find(c => c.valorX === x && c.valorY === y);
      return c ? c.total : 0;
    };

    const encabezado = cols.map(col =>
      `<th class="small align-bottom text-end" title="${escapar(col)}">${escapar(corto(col, 34))}</th>`).join('');

    const cuerpo = filas.map(fila => {
      const tf = totalFila[fila];
      const celdasHtml = cols.map(col => {
        const v = valor(fila, col);
        const detalle = v ? `${v} titulados — ${escapar(fila)} / ${escapar(col)}` : '';
        return `<td class="small text-end" title="${detalle}" style="${fondoCalor(v, max)}">${v || ''}${v ? `<br><small class="text-muted">${pct1(v, tf)}%</small>` : ''}</td>`;
      }).join('');
      return `<tr><th class="text-start small" title="${escapar(fila)}">${escapar(corto(fila, 40))}</th>${celdasHtml}
        <td class="table-secondary text-end fw-semibold">${tf}<br><small class="text-muted">${pct1(tf, totalTabla)}%</small></td></tr>`;
    }).join('');

    cont.insertAdjacentHTML('beforeend', `
      <div class="${colClase}">
        <div class="card border-0 shadow-sm h-100">
          <div class="card-body">
            <h6 class="fw-bold text-warning mb-2">${titulo}</h6>
            <div class="table-responsive">
              <table class="table table-sm table-bordered align-middle mb-0">
                <thead class="table-light">
                  <tr><th class="text-start">Asignatura \\ Variables </th>${encabezado}<th class="text-end">Total</th></tr>
                </thead>
                <tbody>${cuerpo}</tbody>
              </table>
            </div>
            <div class="small text-muted mt-2">${nota}</div>
          </div>
        </div>
      </div>`);
  }

  function pct1(parte, total) {
    if (!total) return '0.0';
    return (Number(parte) * 100 / Number(total)).toFixed(1);
  }

  function fondoCalor(valor, maximo) {
    if (!valor || !maximo) return '';
    const intensidad = Math.min(0.32, 0.06 + (Number(valor) / Number(maximo)) * 0.26);
    return `background: rgba(13, 110, 253, ${intensidad.toFixed(3)});`;
  }

  // Demanda del empleador (texto abierto -> palabras clave)
  function renderDemanda(cont, d) {
    cont.insertAdjacentHTML('beforeend',
      `<div class="col-12 mt-2"><h6 class="fw-bold text-warning mb-0">Estado Objetivo · Demanda del sector empleador </h6></div>`);

    listaDemanda(cont, 'Nuevas áreas de conocimiento / tendencias', d.demandaTendencias, '#dc3545');
    listaDemanda(cont, 'Nuevas herramientas tecnológicas', d.demandaHerramientas, '#0d6efd');
    listaDemanda(cont, 'Habilidades y competencias fundamentales', d.demandaCompetencias, '#198754');
  }

  function listaDemanda(cont, titulo, datos, color) {
    const filas = (datos && datos.length)
      ? datos.map(x => `
          <div class="d-flex justify-content-between small">
            <span>${escapar(x.palabra)}</span>
            <span class="text-muted">${x.total} menciones · ${x.porcentaje}%</span>
          </div>
          <div class="progress mb-2" style="height:6px">
            <div class="progress-bar" style="width:${x.porcentaje}%;background:${color}"></div>
          </div>`).join('')
      : '<p class="text-muted small mb-0">Sin menciones registradas.</p>';

    cont.insertAdjacentHTML('beforeend', `
      <div class="col-lg-4">
        <div class="card border-0 shadow-sm h-100">
          <div class="card-body">
            <h6 class="fw-bold text-warning">${titulo}</h6>
            ${filas}
          </div>
        </div>
      </div>`);
  }

  // Resumen textual
  function renderResumen(cont, d) {
    if (!cont) return;

    var rr = (d && d.resumenRecomendaciones) || {};

    var h = '<div class="col-12 mt-4">' +
            '<div class="card border-warning shadow-sm">' +
            '<div class="card-header bg-warning text-dark fw-bold">Resumen y recomendaciones</div>' +
            '<div class="card-body">';

    if (!rr.hayDatos) {
      h += '<p class="small text-muted mb-0">' +
          esc(rr.mensaje || 'Sin datos disponibles.') +
          '</p></div></div></div>';
      cont.insertAdjacentHTML('beforeend', h);
      return;
    }

    h += '<div class="small mb-3"><strong>Hallazgos breves</strong><ul class="mb-0 ps-3">';
    (rr.hallazgos || []).forEach(function (x) {
      h += '<li>' + esc(x) + '</li>';
    });
    h += '</ul></div>';

    (rr.recomendaciones || []).forEach(function (t) {
      h += '<div class="border-start border-' + esc(t.color) + ' border-4 ps-3 mb-3">' +
            '<span class="badge bg-' + esc(t.color) + ' mb-2">' + esc(t.area) + '</span>' +
            '<div class="small mb-1"><strong>Hallazgo (por qué):</strong> ' + esc(t.hallazgo) + '</div>' +
            '<div class="small mb-1"><strong>Lineamiento (qué):</strong> ' + esc(t.lineamiento) + '</div>' +
            '<div class="small"><strong>Responsable (quién):</strong> ' + esc(t.responsable) + '</div>' +
          '</div>';
    });

    h += '<div class="small text-muted">Análisis descriptivo. No se afirma significancia estadística.</div>';
    h += '</div></div></div>';

    cont.insertAdjacentHTML('beforeend', h);

    function esc(x) {
      return String(x == null ? '' : x)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');
    }
  }

  /** Recorta etiquetas largas; el texto completo queda en el tooltip (title). */
  function corto(s, n) {
    s = String(s == null ? '' : s);
    return s.length > n ? s.slice(0, n - 1) + '…' : s;
  }

  function escapar(s) {
    return String(s == null ? '' : s)
      .replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;')
      .replaceAll('"', '&quot;').replaceAll("'", '&#39;');
  }
})();

/* CRUCES_CONTEXTO_BRECHAS */
(function () {
  'use strict';

  var BLOQUES = [
    {
      id: 'SituacionVida',
      clave: 'cruceSituacionVidaProfesional',
      titulo: 'Situación laboral × años de vida profesional',
      etiquetas: ['situación laboral', 'años de vida profesional'],
      params: ['situacion', 'vida'],
      nota: 'Situación laboral confrontada con años de vida profesional.'
    },
    {
      id: 'PostgradoSector',
      clave: 'crucePostgradoSector',
      titulo: 'Área de interés de posgrado × rubro de la organización donde trabaja (sector)',
      etiquetas: ['área de posgrado', 'rubro de la organización'],
      params: ['postgrado', 'sector'],
      nota: 'Área de interés de posgrado confrontada con el rubro de la organización donde trabaja actualmente.'
    }
  ];

  window.renderCrucesContextoBrechas = function (cont, datos) {
    if (!cont) return;
    BLOQUES.forEach(function (b) {
      renderBloque(cont, b, (datos && datos[b.clave]) || {});
    });
  };

  function esc(x) {
    return String(x == null ? '' : x)
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&#39;');
  }

  function num(x, d) {
    return x == null || isNaN(Number(x)) ? '—' : Number(x).toFixed(d).replace('.', ',');
  }

  function pct(v, total) {
    return total ? Math.round((v / total) * 1000) / 10 : 0;
  }

  function calor(v, max) {
    if (!v || !max) return '';
    var a = Math.min(0.32, 0.06 + (v / max) * 0.26).toFixed(3);
    return 'background: rgba(13, 110, 253, ' + a + ');';
  }

  function renderBloque(cont, b, ini) {
    var cuerpoId = 'cuerpoCruce' + b.id;
    var sx = 'filtroX' + b.id;
    var sy = 'filtroY' + b.id;

    var catsX = ini.categoriasX || ini.filas || [];
    var catsY = ini.categoriasY || ini.columnas || [];

    var estado = { x: 'Todas', y: 'Todas' };
    var version = 0;

    function opciones(lista) {
      return '<option value="Todas">Todas las categorías</option>' +
        lista.map(function (x) {
          return '<option value="' + esc(x) + '">' + esc(x) + '</option>';
        }).join('');
    }

    cont.insertAdjacentHTML('beforeend',
      '<div class="col-12 mt-3">' +
        '<div class="card border-0 shadow-sm">' +
          '<div class="card-body">' +
            '<h6 class="fw-bold text-warning mb-1">' + esc(b.titulo) + '</h6>' +
            '<div class="small text-muted mb-2">' + esc(b.nota) + '</div>' +

            '<div class="d-flex flex-wrap gap-3 mb-2">' +
              '<label class="small mb-0">Filtrar ' + esc(b.etiquetas[0]) + ':' +
                '<select id="' + sx + '" class="form-select form-select-sm ms-2" ' +
                  'style="width:auto;max-width:15rem;">' + opciones(catsX) + '</select>' +
              '</label>' +
              '<label class="small mb-0">Filtrar ' + esc(b.etiquetas[1]) + ':' +
                '<select id="' + sy + '" class="form-select form-select-sm ms-2" ' +
                  'style="width:auto;max-width:15rem;">' + opciones(catsY) + '</select>' +
              '</label>' +
            '</div>' +

            '<div id="' + cuerpoId + '"></div>' +
          '</div>' +
        '</div>' +
      '</div>'
    );

    function valorCelda(celdas, fila, col) {
      for (var i = 0; i < celdas.length; i++) {
        var c = celdas[i];
        if ((c.valorX || c.x) === fila && (c.valorY || c.y) === col) {
          return c.total || 0;
        }
      }
      return 0;
    }

    function pintar(d) {
      var cuerpo = document.getElementById(cuerpoId);
      if (!cuerpo) return;

      var filas = d.filas || [];
      var columnas = d.columnas || [];
      var celdas = d.celdas || [];
      var rf = d.conteoFilas || {};
      var rc = d.conteoCols || {};
      var n = d.totalN || 0;

      var max = 0;
      celdas.forEach(function (c) {
        if ((c.total || 0) > max) max = c.total;
      });

      var h = '<div class="table-responsive">' +
        '<table class="table table-sm table-bordered text-center mb-0">' +
          '<thead class="table-light"><tr>' +
            '<th class="text-start">Categoría</th>';

      columnas.forEach(function (c) {
        h += '<th>' + esc(c) + '</th>';
      });
      h += '<th>Total</th></tr></thead><tbody>';

      filas.forEach(function (f) {
        h += '<tr><th class="text-start">' + esc(f) + '</th>';
        columnas.forEach(function (c) {
          var v = valorCelda(celdas, f, c);
          h += '<td style="' + calor(v, max) + '">' + v +
            (v ? '<br><small>' + num(pct(v, rf[f]), 1) + '%</small>' : '') +
            '</td>';
        });
        h += '<td class="fw-bold">' + (rf[f] || 0) + '</td></tr>';
      });

      h += '<tr class="table-light"><th class="text-start">Total</th>';
      columnas.forEach(function (c) {
        h += '<td class="fw-bold">' + (rc[c] || 0) + '</td>';
      });
      h += '<td class="fw-bold">' + n + '</td></tr></tbody></table></div>';

      var chi = d.chi2 || {};
      h += '<div class="small mt-2"><strong>Chi cuadrado:</strong> ';
      h += d.tieneDatos
        ? ('χ²=' + num(chi.chiCuadrado, 3) +
           ', gl=' + chi.gradosLibertad +
           ', p=' + num(chi.valorP, 3) +
           '. ' + esc(chi.interpretacion || ''))
        : esc(chi.interpretacion || 'No aplicable con los filtros seleccionados.');
      h += '</div>';

      var prom = d.promedioPorGrupo || {};

      [
        ['Promedio por ' + b.etiquetas[0], prom.porFila || []],
        ['Promedio por ' + b.etiquetas[1], prom.porColumna || []]
      ].forEach(function (par) {
        if (!par[1].length) return;
        h += '<div class="small mt-2"><strong>' + esc(par[0]) + ':</strong> ' +
          par[1].map(function (g) {
            return esc(g.grupo) + ': ' + num(g.promedio, 2) + ' (n=' + g.total + ')';
          }).join(' · ') +
          '</div>';
      });

      h += '<div class="small text-muted mt-1">' +
        'Filtros: ' + esc(d.filtroX || 'Todas') + ' / ' + esc(d.filtroY || 'Todas') +
        '</div>';

      cuerpo.innerHTML = h;
    }

    function actualizar() {
      var cuerpo = document.getElementById(cuerpoId);
      if (cuerpo) cuerpo.innerHTML = '<p class="small text-muted">Actualizando…</p>';

      var mia = ++version;
      var q = new URLSearchParams();
      q.set(b.params[0], estado.x);
      q.set(b.params[1], estado.y);

      fetch('/api/reportes/brechas?' + q.toString())
        .then(function (r) {
          if (!r.ok) throw new Error('HTTP ' + r.status);
          return r.json();
        })
        .then(function (j) {
          if (mia === version) pintar((j && j[b.clave]) || {});
        })
        .catch(function (e) {
          if (mia !== version) return;
          var c = document.getElementById(cuerpoId);
          if (c) {
            c.innerHTML = '<div class="alert alert-danger small">Error: ' + esc(e.message) + '</div>';
          }
        });
    }

    document.getElementById(sx).addEventListener('change', function (e) {
      estado.x = e.target.value;
      actualizar();
    });

    document.getElementById(sy).addEventListener('change', function (e) {
      estado.y = e.target.value;
      actualizar();
    });

    pintar(ini);
  }
})();
