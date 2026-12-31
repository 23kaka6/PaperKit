'use strict';

function getRanges() {
  if ($('#split').value !== 'custom')
    return pages.filter((p) => selected.has(p.page)).map((p) => ({ start: p.page, end: p.page }));
  return $('#ranges')
    .value.split(/[,，]/)
    .map((s) => {
      const m = s.trim().match(/^(\d+)(?:\s*[-–]\s*(\d+))?$/);
      if (!m) throw Error('请按 1-3, 5 这样的格式填写页码');
      const start = +m[1],
        end = +(m[2] || m[1]);
      if (start < 1 || end < start || end > pages.length)
        throw Error('请输入 1 至 ' + pages.length + ' 之间的有效范围');
      return { start, end };
    });
}
const perBatch = 10;
let batch = 0,
  selected = new Set(),
  enlarged = 1,
  sheetRequest = 0;
async function thumbnails(start) {
  const res = await post('thumbnails', { file: files[0], start, count: perBatch });
  return { count: Number(res.headers.get('X-Pages')), images: await res.json() };
}
function splitForm() {
  batch = 0;
  selected.clear();
  return `<div class="tools split-top">
    <label for="split">拆分方式</label>
    <select id="split"><option value="each">选中页分别保存</option><option value="one">选中页合成一份 PDF</option><option value="custom">自定义页码范围</option></select>
    <div class="spacer"></div><div id="pickGroup">
    ${button('all', '全选', 'link') + button('invert', '反选', 'link') + button('none', '清空', 'link')}</div></div>
    <div class="field" id="rangeField" hidden><label for="ranges">页码范围</label><input id="ranges" placeholder="例如 1-3, 4, 5-8"></div>
    <div class="thumbs" aria-label="页面缩略图"></div><div class="row" id="pageBar"></div>
    <p id="splitHint"></p>`;
}
async function showBatch(n, images) {
  const seq = ++sheetRequest;
  const grid = $('.thumbs'),
    total = Math.ceil(pages.length / perBatch);
  batch = n;
  const start = batch * perBatch + 1;
  grid.innerHTML = '<p>正在生成缩略图…</p>';
  $('#pageBar').innerHTML =
    total <= 1
      ? ''
      : button('batch', '上一组', 'secondary', '', n - 1, n === 0) +
        `<p>第 ${start} – ${Math.min(start + perBatch - 1, pages.length)} 页，共 ${pages.length} 页</p>` +
        button('batch', '下一组', 'secondary', '', n + 1, n === total - 1);
  try {
    const data = images || (await thumbnails(start)).images;
    if (!grid.isConnected || seq !== sheetRequest) return;
    grid.innerHTML = data
      .map((base64, i) => {
        const p = start + i;
        return `<div class="thumb" data-num="${p}">
        <button class="paper" data-do="toggle" data-value="${p}" aria-label="选择第 ${p} 页">
          <img alt="第 ${p} 页缩略图" src="data:image/png;base64,${base64}"><span class="tick">${icon('check')}</span>
        </button>
        <div class="row"><button data-do="toggle" data-value="${p}">第 ${p} 页</button>
        ${action('zoom', '放大第 ' + p + ' 页', 'zoom', p)}</div></div>`;
      })
      .join('');
    updateSplit();
  } catch (error) {
    if (grid.isConnected) grid.innerHTML = button('batch', '加载失败，重试', 'secondary', '', n);
  }
}
function updateSplit() {
  const custom = $('#split').value === 'custom',
    one = $('#split').value === 'one';
  $('#rangeField').hidden = !custom;
  $('#pickGroup').hidden = custom;
  const hint = $('#splitHint');
  let count = selected.size;
  if (custom) {
    selected.clear();
    try {
      const ranges = getRanges();
      count = ranges.length;
      for (const { start, end } of ranges) {
        for (let p = start; p <= end; p++) selected.add(p);
      }
      hint.textContent = '将按输入顺序生成 ' + count + ' 份 PDF' + (count > 1 ? '，打包为 ZIP 下载。' : '。');
    } catch (e) {
      count = 0;
      hint.textContent = $('#ranges').value ? e.message : '可点击缩略图添加页码，也可手动输入连续范围。';
    }
  } else {
    hint.textContent = !count
      ? '点击缩略图选择需要的页面，点击放大镜查看大图。'
      : one
        ? '将按原始顺序导出为一份 PDF。'
        : count > 1
          ? '将生成 ' + count + ' 份单页 PDF，打包为 ZIP 下载。'
          : '将导出一份单页 PDF。';
  }
  $('#selectedCount').textContent = `已选 ${selected.size} / ${pages.length} 页`;
  $('#stage [data-do="submit"]').disabled = !count;
  for (const card of document.querySelectorAll('.thumb')) {
    const active = selected.has(+card.dataset.num);
    card.classList.toggle('selected', active);
    card.querySelector('.paper').setAttribute('aria-pressed', active);
  }
  if ($('#inspect').open) $('#zoomToggle').textContent = selected.has(enlarged) ? '取消选择' : '选择此页';
}
function togglePage(p) {
  if ($('#split').value === 'custom') {
    const input = $('#ranges');
    let ranges = input.value.trim() ? getRanges() : [];
    if (selected.has(p)) {
      ranges = ranges.flatMap((r) =>
        p < r.start || p > r.end
          ? [r]
          : [
              { start: r.start, end: p - 1 },
              { start: p + 1, end: r.end },
            ].filter((a) => a.start <= a.end)
      );
    } else ranges.push({ start: p, end: p });
    input.value = ranges.map((r) => (r.start === r.end ? r.start : r.start + '-' + r.end)).join(', ');
  } else if (selected.has(p)) selected.delete(p);
  else selected.add(p);
  updateSplit();
}
async function zoomPage(p) {
  enlarged = p;
  const modal = $('#inspect');
  if (!modal.open) modal.showModal();
  $('#zoomTitle').textContent = `第 ${p} / ${pages.length} 页`;
  $('#zoomView').textContent = '正在加载…';
  $('#zoomBack').disabled = p === 1;
  $('#zoomNext').disabled = p === pages.length;
  updateSplit();
  try {
    const info = await preview(p);
    if (!modal.open || enlarged !== p) return;
    $('#zoomView').innerHTML = `<img src="${info.url}" alt="第 ${p} 页大图">`;
    $('#zoomView').scrollTop = 0;
  } catch (e) {
    $('#zoomView').textContent = e.message;
  }
}
function splitAction(op, i) {
  switch (op) {
    case 'batch':
      return showBatch(i);
    case 'toggle':
      return togglePage(i);
    case 'all':
      selected = new Set(pages.map((p) => p.page));
      break;
    case 'none':
      selected.clear();
      break;
    case 'invert':
      selected = new Set(pages.map((p) => p.page).filter((p) => !selected.has(p)));
      break;
    case 'zoom':
      return zoomPage(i);
    case 'zoomBack':
      return zoomPage(enlarged - 1);
    case 'zoomNext':
      return zoomPage(enlarged + 1);
    case 'zoomToggle':
      return togglePage(enlarged);
    case 'zoomClose':
      return $('#inspect').close();
    default:
      return;
  }
  updateSplit();
}
$('#inspect').onkeydown = (e) => {
  if (e.key === 'ArrowRight' && enlarged < pages.length) zoomPage(enlarged + 1);
  if (e.key === 'ArrowLeft' && enlarged > 1) zoomPage(enlarged - 1);
};
