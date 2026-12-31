'use strict';

const stage = $('#stage'),
  pick = $('#pick');
const api = '/api/v1/tools/';
const MAX_FILE_BYTES = 10 * 1024 * 1024;
const MAX_HISTORY = 10;
const tabs = { convert: '格式转换', merge: '合并 PDF', split: '拆分 PDF', edit: '编辑 PDF' };
let tab = 'convert',
  preset = '',
  filter = 'all',
  files = [],
  busy = false,
  engine = false,
  records = [];
let pages = [],
  current = 0,
  mode = 'body',
  previews = new Map(),
  previewSeq = 0;

function showHistory(active) {
  const canvas = $('.canvas');
  if (active && canvas?.clientWidth) canvas.dataset.savedWidth = canvas.clientWidth;
  $('#workspace').hidden = active;
  $('#history').hidden = !active;
  if (
    !active &&
    pages[current] &&
    canvas?.dataset.savedWidth &&
    Number(canvas.dataset.savedWidth) !== canvas.clientWidth
  )
    drawPage();
  for (const b of document.querySelectorAll('nav button')) {
    b.classList.toggle('on', b.dataset.do === (active ? 'history' : 'home'));
    if (b.classList.contains('on')) b.setAttribute('aria-current', 'page');
    else b.removeAttribute('aria-current');
  }
}

function reset(next = 'convert', shortcut = '') {
  previewSeq++;
  previews.forEach((p) => URL.revokeObjectURL(p.url));
  previews.clear();
  files = [];
  pages = [];
  current = 0;
  mode = 'body';
  tab = next;
  preset = shortcut;
  showHistory(false);
  $('#tabs').innerHTML = Object.entries(tabs)
    .map(([key, label]) => button('tab', label, key === tab ? 'on' : '', key, key))
    .join('');
  $('#tabs .on').setAttribute('aria-current', 'true');
  $('#quick').hidden = tab !== 'convert';
  const [direction, key] = preset.split('-');
  const pdf = tab !== 'convert' || direction === 'out';
  pick.accept = pdf ? formats.pdf.accept : key ? formats[key].accept : acceptAll;
  pick.multiple = tab === 'merge';
  const hints = {
    convert: '支持 PDF、Word、Excel、PPT 和 Markdown',
    merge: '选择 2 至 10 个 PDF 文件，可拖放多份文件',
    split: '预览缩略图，选择页面或按页码范围拆分',
    edit: '编辑正文、调整页面顺序，添加标注和签名',
  };
  const hint = key ? '支持 ' + pick.accept.replaceAll(',', '、') + ' 文件' : hints[tab];
  const title = key ? conversionTitle(direction, key) : pdf ? '拖放 PDF 到这里' : '拖放文件到这里';
  stage.innerHTML = `<div class="drop" data-do="pick">
    <div class="drop-copy">
      ${key ? button('home', '全部格式', 'back', 'back') : ''}
      <h1>${title}</h1><p>${hint}</p>
      <div class="drop-actions">
        ${button('pick', '选择文件', 'primary', 'upload')}
        ${!key || pdf || key === 'md' ? button('sample', '使用示例', 'demo', 'demo') : ''}
      </div>
      <small>单个文件最大 10 MB</small>
    </div>
    <img draggable="false" src="folder.svg" alt="">
  </div>`;
  if (!$('#quick').hidden) cards();
}

function historyView() {
  showHistory(true);
  $('#history').innerHTML =
    `<div class="section-title"><h2>处理记录</h2>${records.length ? button('clear', '清空记录') : ''}</div>
  <div class="panel">${records.length ? records.map((r, i) => fileRow(r, button('download', '下载', 'secondary', 'download', i), r.time + ' · ')).join('') + '<p>仅保留本标签页最近 10 份结果，刷新后清空。</p>' : '<div class="center empty">' + icon('history') + '<h2>暂无处理记录</h2><p>完成转换或编辑后，可在此重新下载文件。</p>' + button('home', '返回工作台', 'primary') + '</div>'}</div>`;
}

async function post(route, fields) {
  const form = new FormData();
  for (const [k, value] of Object.entries(fields)) {
    for (const item of [].concat(value)) form.append(k, item);
  }
  const res = await fetch(route.startsWith('/') ? route : api + route, { method: 'POST', body: form });
  if (!res.ok) {
    const error = await res.json().catch(() => ({}));
    throw Error(
      error.message || error.detail || (res.status === 413 ? '文件太大' : '处理失败，请检查文件和参数')
    );
  }
  return res;
}
async function waitFor(title, task) {
  const previous = document.createDocumentFragment();
  while (stage.firstChild) previous.append(stage.firstChild);
  busy = true;
  stage.innerHTML = `<div class="center"><div class="spinner"></div><h2>${title}</h2><p>请保持页面打开，扫描件识别可能需要更长时间</p></div>`;
  try {
    await task();
  } catch (error) {
    stage.replaceChildren(previous);
    toast(error.message);
  } finally {
    busy = false;
  }
}
async function sample() {
  const text =
    '# PaperKit 工作示例\n\n这是一份供您试用文档转换、合并、拆分和编辑功能的示例文件。\n\n## 本周采购清单\n\n| 项目 | 数量 | 小计 |\n|---|---|---|\n| 文件夹 | 12 | 96 元 |\n| 打印纸 | 5 | 125 元 |\n| 笔记本 | 8 | 80 元 |\n\n## 备注\n\n- 请核对采购明细\n- 确认后交由财务归档';
  const file = new File([text], '示例清单.md');
  if (preset === 'in-md') return choose([file]);
  let samples = [];
  await waitFor('正在生成示例', async () => {
    const blob = await (await post('convert', { file, target: 'pdf' })).blob();
    if (tab === 'merge') samples = [new File([blob], '示例一.pdf'), new File([blob], '示例二.pdf')];
    else if (tab === 'split' || tab === 'edit')
      samples = [new File([await (await post('merge', { files: [blob, blob] })).blob()], '示例清单.pdf')];
    else samples = [new File([blob], '示例清单.pdf')];
  });
  if (samples.length) await choose(samples);
}
async function preview(page, changes = []) {
  const file = files[0],
    key = page + ':' + JSON.stringify(changes);
  if (previews.has(key)) return previews.get(key);
  const res = await post('preview', { file, page, changes: JSON.stringify(changes) });
  const url = URL.createObjectURL(await res.blob());
  if (files[0] !== file) {
    URL.revokeObjectURL(url);
    throw Error('文件已切换');
  }
  const info = {
    url,
    rotation: Number(res.headers.get('X-Rotation')),
    count: Number(res.headers.get('X-Pages')),
    width: Number(res.headers.get('X-Page-Width')) || 595,
    height: Number(res.headers.get('X-Page-Height')) || 842,
  };
  if (previews.size >= 6) {
    const oldest = previews.keys().next().value;
    URL.revokeObjectURL(previews.get(oldest).url);
    previews.delete(oldest);
  }
  previews.set(key, info);
  return info;
}
async function choose(input) {
  const next = Array.from(input);
  if (!next.length) return;
  if (next.length + files.length > (pick.multiple ? 10 : 1))
    throw Error(pick.multiple ? '最多可合并 10 个文件' : '请每次选择一个文件');
  for (const f of next) {
    if (!f.size || f.size > MAX_FILE_BYTES) throw Error('文件不能为空或超过 10 MB');
    if (!kind(f) || !accepts(f.name, pick.accept)) throw Error('请选择符合要求的文件，支持 ' + pick.accept);
  }
  files.push(...next);
  $('#quick').hidden = true;
  if (tab === 'split' || tab === 'edit') {
    await waitFor('正在读取 PDF', async () => {
      const first = tab === 'split' ? await thumbnails(1) : await composePage({ page: 1 });
      pages = Array.from({ length: first.count }, (_, i) => ({ page: i + 1, rotation: 0, marks: [] }));
      configure(tab === 'edit' ? first : null);
      if (tab === 'split') await showBatch(0, first.images);
    });
    if (!pages.length) reset(tab, preset);
  } else configure();
}

function configure(initial = null) {
  const list = files
    .map((f, i) =>
      fileRow(
        f,
        (tab === 'merge'
          ? action('prev', '上移', 'up', i, !i) + action('next', '下移', 'down', i, i === files.length - 1)
          : '') + action('remove', '移除文件', 'x', i)
      )
    )
    .join('');
  let form = '',
    submit = { convert: '开始转换', merge: '合并 PDF', split: '拆分 PDF', edit: '保存 PDF' }[tab];
  if (tab === 'convert') form = conversionForm();
  if (tab === 'merge')
    form =
      button('pick', '添加 PDF', 'secondary', 'add') + '<p>按列表顺序从上到下合并，使用箭头调整顺序。</p>';
  if (tab === 'split') form = splitForm();
  if (tab === 'edit') form = editorForm();
  const actions =
    button('home', '取消') + button('submit', submit, 'primary', '', '', tab === 'merge' && files.length < 2);
  stage.innerHTML = list + form + '<div class="actions">' + actions + '</div>';
  if (tab === 'edit') {
    mode = 'body';
    $('[data-do="undo"]').hidden = true;
    drawPage(initial);
  }
  if (tab === 'split')
    $('#stage .actions').insertAdjacentHTML(
      'afterbegin',
      '<b id="selectedCount"></b><div class="spacer"></div>'
    );
  options();
}
function options() {
  if ($('#slideField')) updateConversion();
  if ($('#split')) updateSplit();
}
async function submit() {
  let route = tab,
    data = { file: files[0] },
    extension = 'pdf';
  if (tab === 'convert') {
    extension = data.target = $('#target').value;
    data.ocr = $('#ocr')?.value || 'auto';
    data.slides = $('#slides')?.value || 'layout';
    data.word = $('#word')?.value || 'layout';
  }
  if (tab === 'merge') data = { files };
  if (tab === 'split') {
    const ranges = getRanges();
    data.ranges = JSON.stringify(ranges);
    if (!ranges.length) throw Error('请先选择需要拆分的页面');
    data.combine = $('#split').value === 'one';
    if (ranges.length > 1 && !data.combine) extension = 'zip';
  }
  if (tab === 'edit') {
    data.pages = JSON.stringify(pages);
  }
  await waitFor('正在处理文档', async () => {
    const blob = await (await post(route, data)).blob();
    const name =
      files[0].name.replace(/\.[^.]+$/, '') +
      { merge: '-合并', split: '-拆分', edit: '-编辑', convert: '' }[tab] +
      '.' +
      extension;
    records.unshift({ name, blob, size: blob.size, time: new Date().toLocaleTimeString() });
    records.length = Math.min(MAX_HISTORY, records.length);
    stage.innerHTML = `<div class="center">${icon('check')}<h2>处理完成</h2><p class="result">${esc(name)} · ${size(blob)}</p>
      <div class="actions">${button('again', '继续处理') + button('download', '下载文件', 'primary', 'download', 0)}</div></div>`;
  });
}
function download(index) {
  const record = records[index];
  const link = document.createElement('a');
  link.href = URL.createObjectURL(record.blob);
  link.download = record.name;
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 30000);
}

async function handle(op, value) {
  if (op === 'help') return $('#help').showModal();
  if (op === 'close') return $('#help').close();
  if (busy) return toast('请等待当前处理完成');
  const i = +value;
  switch (op) {
    case 'home':
      return $('#workspace').hidden ? showHistory(false) : reset();
    case 'again':
      return reset(tab);
    case 'tab':
      if (tab === value && files.length && $('#stage .file')) return;
      return reset(value);
    case 'history':
      return historyView();
    case 'clear':
      records = [];
      return historyView();
    case 'filter':
      filter = value;
      return cards();
    case 'quick':
      reset('convert', value);
      return window.scrollTo({ top: 0, behavior: 'smooth' });
    case 'sample':
      return sample();
    case 'pick':
      return pick.click();
    case 'remove':
      files.splice(i, 1);
      return files.length ? configure() : reset(tab, preset);
    case 'submit':
      return submit();
    case 'download':
      return download(i);
    case 'signature':
      return signatures.open();
    case 'flowUndo':
    case 'flowRedo':
    case 'bold':
    case 'italic':
    case 'revert':
      return flowAction(op);
    case 'body':
    case 'text':
    case 'highlight':
      return setEditMode(op);
    case 'page':
      current = i;
      break;
    case 'prev':
    case 'next': {
      const items = tab === 'merge' ? files : pages,
        from = tab === 'merge' ? i : current;
      const to = from + (op === 'prev' ? -1 : 1);
      if (!items[to]) return;
      [items[from], items[to]] = [items[to], items[from]];
      if (tab === 'merge') return configure();
      current = to;
      break;
    }
    case 'rotate': {
      const p = pages[current];
      if (p.marks.length) return toast('请先撤销当前页的标注，再旋转页面');
      p.rotation = (p.rotation + 90) % 360;
      break;
    }
    case 'blank':
      pages.splice(++current, 0, { page: 0, rotation: 0, marks: [] });
      break;
    case 'delete':
      if (pages.length === 1) return toast('请至少保留一页');
      pages.splice(current, 1);
      current = Math.min(current, pages.length - 1);
      break;
    case 'undo':
      pages[current].marks.pop();
      if ($('#sheet')) renderMarks();
      return;
    default:
      if (tab === 'split') return splitAction(op, i);
      return;
  }
  await drawPage();
}
document.addEventListener('click', (e) => {
  const b = e.target.closest('[data-do]');
  if (b) handle(b.dataset.do, b.dataset.value).catch((error) => toast(error.message));
});
pick.onchange = () => {
  const selected = [...pick.files];
  pick.value = '';
  choose(selected).catch((e) => toast(e.message));
};
stage.onchange = options;
stage.oninput = (e) => {
  if (e.target.id === 'ranges') updateSplit();
};
document.ondragover = (e) => {
  e.preventDefault();
  $('.drop')?.classList.add('over');
};
document.ondragleave = (e) => {
  if (!e.relatedTarget) $('.drop')?.classList.remove('over');
};
document.ondrop = (e) => {
  e.preventDefault();
  $('.drop')?.classList.remove('over');
  if (
    !busy &&
    !$('dialog[open]') &&
    !$('#workspace').hidden &&
    ($('.drop') || (tab === 'merge' && $('#stage .file')))
  )
    choose(e.dataTransfer.files).catch((error) => toast(error.message));
};
let resizeTimer;
window.onresize = () => {
  clearTimeout(resizeTimer);
  resizeTimer = setTimeout(() => {
    if (!$('#workspace').hidden && $('#sheet') && !document.activeElement?.matches('.paragraph')) drawPage();
  }, 180);
};
reset();
fetch(api + 'status')
  .then((r) => r.json())
  .then((s) => {
    engine = s.office;
    $('#status').innerHTML = icon('shield') + '本地处理';
    $('#status').title = engine ? '已连接本地 Office 引擎' : 'Office 转 PDF 使用文字重排';
  })
  .catch(() => {
    $('#status').classList.add('offline');
    $('#status').textContent = '服务未连接';
  });
