(() => {
  const CFG = {
    pregunta: 37,        
    unEmpleo: '1',       
    colorBase: '#0d6efd',
    colorModa: '#198754'
  };

  let grafico = null;
  let version = 0;       
  const $ = id => document.getElementById(id);
  const esc = t => String(t ?? '').replace(/[&<>"']/g, c => (
    { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const num = (v, d = 1) => Number(v).toLocaleString('es-BO', { minimumFractionDigits: d, maximumFractionDigits: d });

  const etiqueta = cat => /^\d+$/.test(cat) ? `${cat} ${cat === '1' ? 'empleo' : 'empleos'}` : `${cat} empleos`;

  async function api(url) {
    const res = await fetch(url);
    if (!res.ok) throw new Error((await res.text()) || `Error ${res.status}`);
    return res.json();
  }

  async function cargar() {
    const cont = $('contenedorEmpleos');
    const mi = ++version;
    if (grafico) { grafico.destroy(); grafico = null; }
    cont.innerHTML = '<p class="text-muted">Cargando reporte...</p>';

    try {
      const datos = await api(`/api/analisis/frecuencias?pregunta=${CFG.pregunta}`);
      if (mi !== version) return;
      if (!datos.length) {
        cont.innerHTML = '<div class="alert alert-warning mb-0">Aún no hay respuestas para esta pregunta.</div>';
        return;
      }

      // ---- Cálculos (mismas fórmulas del informe de calidad) ----
      const n = datos.reduce((s, d) => s + d.total, 0);          // n = Σ fi
      let acumulada = 0;
      const filas = datos.map(d => {
        acumulada += d.total;                                     // Fi = Σ fi
        return { cat: d.respuesta, fi: d.total, hi: d.total / n, pct: 100 * d.total / n, Fi: acumulada };
      });
      const maxFi = Math.max(...filas.map(f => f.fi));
      const moda = filas.filter(f => f.fi === maxFi);             // puede haber empate
      const fiUno = filas.find(f => f.cat === CFG.unEmpleo)?.fi ?? 0;
      const masDeUno = 100 * (n - fiUno) / n;

      const aviso = fiUno === 0
        ? `<div class="alert alert-warning py-2 small">No hay titulados con «${esc(CFG.unEmpleo)}» empleo. Si no es lo esperado, revise los textos de las opciones de la pregunta ${CFG.pregunta}.</div>`
        : '';

      const kpi = (titulo, valor, detalle, color) => `
        <div class="col-md-4"><div class="card border-0 shadow-sm h-100"><div class="card-body text-center">
          <div class="small text-muted">${titulo}</div>
          <div class="fs-3 fw-bold text-${color}">${valor}</div>
          <div class="small text-muted">${detalle}</div>
        </div></div></div>`;

      const tabla = filas.map(f => `
        <tr class="${moda.includes(f) ? 'table-success' : ''}">
          <td class="text-start">${esc(etiqueta(f.cat))}</td>
          <td>${f.fi}</td><td>${num(f.hi, 3)}</td><td>${num(f.pct, 1)}%</td><td>${f.Fi}</td>
        </tr>`).join('');

      cont.innerHTML = `
        ${aviso}
        <div class="row g-3 mb-4">
          ${kpi('Titulados que respondieron', n, 'n = Σ fi', 'primary')}
          ${kpi('Moda', moda.map(m => esc(etiqueta(m.cat))).join(' y '), `${maxFi} titulados en cada categoría modal`, 'success')}
          ${kpi('Con más de un empleo', num(masDeUno, 1) + '%', `${n - fiUno} de ${n} titulados`, 'warning')}
        </div>
        <div class="card border-0 shadow-sm mb-4"><div class="card-body">
          <h6 class="fw-bold text-primary mb-1">Cantidad de empleos desempeñados desde la titulación</h6>
          <p class="text-muted small mb-3">Cada barra cuenta los titulados que han tenido esa cantidad de empleos. En verde, la categoría más frecuente.</p>
          <canvas id="gEmpleos" height="120" role="img" aria-label="Gráfico de barras: titulados según la cantidad de empleos desde la titulación"></canvas>
        </div></div>
        <div class="card border-0 shadow-sm"><div class="card-body">
          <h6 class="fw-bold text-primary mb-3">Tabla de frecuencias</h6>
          <div class="table-responsive"><table class="table table-bordered table-sm text-center align-middle mb-2">
            <thead class="table-light"><tr>
              <th class="text-start">Cantidad de empleos</th><th>fi</th><th>hi = fi ÷ n</th><th>% = hi × 100</th><th>Fi (acumulada)</th>
            </tr></thead>
            <tbody>${tabla}
              <tr class="table-secondary fw-bold"><td class="text-start">Total</td><td>${n}</td><td>${num(1, 3)}</td><td>100,0%</td><td></td></tr>
            </tbody></table></div>
          <p class="small text-muted mb-0">fi: cantidad de titulados en la categoría · hi: frecuencia relativa · Fi: frecuencia acumulada (Σ fi hasta la categoría) · Fila verde: moda.</p>
        </div></div>`;

      grafico = new Chart($('gEmpleos'), {
        type: 'bar',
        data: {
          labels: filas.map(f => etiqueta(f.cat)),
          datasets: [{ data: filas.map(f => f.fi),
                       backgroundColor: filas.map(f => moda.includes(f) ? CFG.colorModa : CFG.colorBase) }]
        },
        options: {
          plugins: {
            legend: { display: false },
            tooltip: { callbacks: { label: c => `${c.raw} titulados (${num(filas[c.dataIndex].pct, 1)}%)` } }
          },
          scales: {
            x: { title: { display: true, text: 'Cantidad de empleos' } },
            y: { beginAtZero: true, ticks: { precision: 0 }, title: { display: true, text: 'Titulados' } }
          }
        }
      });
    } catch (e) {
      if (mi !== version) return;
      cont.innerHTML = `<div class="alert alert-danger">No se pudo cargar el reporte: ${esc(e.message)}
        <button type="button" class="btn btn-sm btn-outline-danger ms-2" id="btnReintentarEmpleos">Reintentar</button></div>`;
      $('btnReintentarEmpleos').addEventListener('click', cargar);
    }
  }

  window.cargarReporteEmpleos = cargar;
})();