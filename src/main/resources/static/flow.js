'use strict';
// Store only user edits in the page plan. The PDF remains the source for untouched content.
const undoStacks = new WeakMap();
let session = null;
const activeFlow = (s) => s === session && s.seq === previewSeq && s.host.isConnected && mode === 'body';
function stackFor(p) {
  if (!undoStacks.has(p)) undoStacks.set(p, { undo: [], redo: [] });
  return undoStacks.get(p);
}
async function composePage(p, signal) {
  const data = new FormData();
  data.append('file', files[0]);
  data.append('page', p.page);
  data.append('flow', JSON.stringify(p.flow || []));
  const response = await fetch(api + 'compose', { method: 'POST', body: data, signal });
  if (!response.ok) {
    const error = await response.json().catch(() => ({}));
    throw Error(error.message || '无法更新排版，请撤销最后一次修改');
  }
  return response.json();
}
async function annotatedPreview(p) {
  const data = await composePage(p);
  const swap = data.rotation % 180 !== 0;
  return {
    width: swap ? data.height : data.width,
    height: swap ? data.width : data.height,
    url: 'data:image/png;base64,' + data.images[0],
  };
}
function flowTools(s) {
  const field = s.active,
    stack = stackFor(s.page);
  for (const id of ['pt', 'ink', 'bold', 'italic']) $('#' + id).disabled = !field;
  $('[data-do="flowUndo"]').disabled = !stack.undo.length;
  $('[data-do="flowRedo"]').disabled = !stack.redo.length;
  $('[data-do="revert"]').disabled = !field;
  if (!field) return;
  const b = field.block,
    edit = s.page.flow.find((e) => e.id === b.id) || {};
  const size = Math.round((edit.size ?? b.size) * 10) / 10;
  if (![...$('#pt').options].some((o) => +o.value === size)) $('#pt').add(new Option(size + ' pt', size));
  $('#pt').value = String(size);
  $('#ink').value = edit.color || b.color;
  for (const id of ['bold', 'italic']) {
    const on = edit[id] ?? b[id];
    $('#' + id).classList.toggle('on', on);
    $('#' + id).setAttribute('aria-pressed', on);
  }
  $('[data-do="revert"]').disabled = edit.id === undefined;
}
function remember(s) {
  const history = stackFor(s.page);
  history.undo.push(s.page.flow);
  if (history.undo.length > 80) history.undo.shift();
  history.redo = [];
}
function flowAction(op, value) {
  const s = session;
  if (!s || !activeFlow(s)) return;
  const history = stackFor(s.page);
  if (op === 'flowUndo' || op === 'flowRedo') {
    const [from, to] = op === 'flowUndo' ? [history.undo, history.redo] : [history.redo, history.undo];
    if (!from.length) return;
    to.push(s.page.flow);
    s.page.flow = from.pop();
  } else {
    const field = s.active;
    if (!field) return;
    const b = field.block,
      id = b.id;
    remember(s);
    const old = s.page.flow.find((e) => e.id === id);
    s.page.flow = s.page.flow.filter((e) => e.id !== id);
    if (op !== 'revert') {
      const edit = { ...old, id, text: field.value };
      edit[op] = value ?? !(old?.[op] ?? b[op]);
      s.page.flow.push(edit);
    }
  }
  const refocus = op === 'bold' || op === 'italic' || op === 'size' || op === 'color';
  s.refocus = refocus
    ? { id: s.active.block.id, start: s.active.selectionStart, end: s.active.selectionEnd }
    : null;
  s.active = null;
  flowTools(s);
  queueLayout(s, 0, true);
}
function queueLayout(s, delay = 320, reset = false) {
  clearTimeout(s.timer);
  s.request?.abort();
  $('#flowStatus').textContent = '正在排版…';
  const request = new AbortController();
  s.request = request;
  s.timer = setTimeout(async () => {
    if (!activeFlow(s)) return;
    try {
      const data = await composePage(s.page, request.signal);
      if (!activeFlow(s) || request.signal.aborted) return;
      paintDocument(s, data, reset);
    } catch (e) {
      if (activeFlow(s) && !request.signal.aborted) {
        $('#flowStatus').textContent = e.message;
        $('#flowStatus').classList.add('warning');
      }
    }
  }, delay);
}
function typography(field, b) {
  const family = {
    Times: '"Times New Roman",serif',
    Courier: '"Courier New",monospace',
    Arial: 'Arial,sans-serif',
  }[b.font];
  const style = field.style,
    scale = field.scale;
  style.fontFamily = family;
  style.fontSize = b.size * scale + 'px';
  style.lineHeight = b.leading * scale + 'px';
  style.fontStyle = b.italic ? 'italic' : 'normal';
  style.fontWeight = b.bold ? '700' : '400';
  style.textAlign = b.center ? 'center' : 'left';
  style.setProperty('--ink-color', b.color);
  style.setProperty('--line', b.leading * scale + 'px');
}
function grow(field) {
  if (field.block.field) return;
  field.style.overflow = 'hidden';
  field.style.height = '1px';
  field.style.height =
    Math.min(
      Math.max(field.scrollHeight + 1, field.block.leading * field.scale),
      Math.max(120, field.parentElement.clientHeight - field.offsetTop)
    ) + 'px';
  field.style.overflow = field.scrollHeight > field.clientHeight ? 'auto' : 'hidden';
}
function makeField(s, b) {
  const field = document.createElement('textarea');
  field.value = b.text;
  field.maxLength = 60000;
  field.spellcheck = false;
  field.autocomplete = 'off';
  field.className = 'paragraph';
  field.setAttribute(
    'aria-label',
    b.field ? '填写横线 ' + b.id : '编辑段落 ' + (b.text.slice(0, 32) || '新段落')
  );
  field.onfocus = () => {
    s.active = field;
    flowTools(s);
    grow(field);
    $('#tip').textContent = field.block.field
      ? '填写单行内容，按 Tab 移到下一处。'
      : '直接输入或粘贴，Enter 换行，Tab 切换段落。点击段落外查看排版。';
  };
  field.onblur = () => {
    field.style.overflow = 'hidden';
    field.scrollTop = 0;
    field.style.height = field.restHeight;
    if (field.dirty && activeFlow(s) && !s.refocus) queueLayout(s, 0);
  };
  field.onkeydown = (e) => {
    if (e.isComposing) return;
    if (e.key === 'Escape') {
      field.blur();
      return;
    }
    if (e.key === 'Enter' && field.block.field) {
      e.preventDefault();
      field.blur();
      return;
    }
    if (e.ctrlKey || e.metaKey) {
      const key = e.key.toLowerCase();
      if (key === 'b' || key === 'i') {
        e.preventDefault();
        flowAction(key === 'b' ? 'bold' : 'italic');
      }
    }
  };
  field.oninput = (e) => {
    if (field.block.field && field.value.includes('\n')) field.value = field.value.replace(/\n/g, ' ');
    grow(field);
    const old = s.page.flow.find((v) => v.id === b.id);
    if (!field.composing) remember(s);
    field.composing = e.isComposing;
    const edit = { ...old, id: b.id, text: field.value };
    s.page.flow = [...s.page.flow.filter((v) => v.id !== b.id), edit];
    field.dirty = true;
    field.classList.add('draft');
    flowTools(s);
    if (!e.isComposing) queueLayout(s);
  };
  field.oncompositionend = () => {
    field.composing = false;
    queueLayout(s);
  };
  return field;
}
function positionField(s, b, field) {
  const scale = s.scale;
  field.block = b;
  field.scale = scale;
  field.classList.toggle('fill', b.field);
  field.classList.toggle(
    'edited',
    s.page.flow.some((v) => v.id === b.id)
  );
  const style = field.style;
  style.left = b.x * scale + 'px';
  style.top = b.y * scale + 'px';
  style.width = b.width * scale + 'px';
  field.restHeight = Math.min(b.height, s.height - b.y) * scale + 'px';
  style.height = field.restHeight;
  typography(field, b);
  field.dirty = false;
  field.classList.remove('draft');
  if (field === document.activeElement) grow(field);
}
function insertParagraph(s, layer, event) {
  if (event.target !== layer || layer.dataset.page !== '0') return;
  const x = Math.min(event.offsetX / s.scale, s.width - 40),
    y = Math.max(0, Math.min(event.offsetY / s.scale - 9, s.height - 24));
  if (x < 0) return;
  const id = Math.min(0, ...s.page.flow.map((e) => e.id)) - 1;
  remember(s);
  s.page.flow = [...s.page.flow, { id, x, y, text: '' }];
  const b = {
    id,
    text: '',
    x,
    y,
    size: 12,
    width: Math.max(20, s.width - x - 24),
    height: 16,
    leading: 15.6,
    font: 'Arial',
    color: '#000000',
  };
  const field = makeField(s, b);
  s.fields.set(id, field);
  positionField(s, b, field);
  layer.append(field);
  field.focus();
}
function paintDocument(s, data, reset) {
  if ($('#workspace').hidden) {
    // Defer measuring hidden pages until the workspace becomes visible again.
    s.host.dataset.savedWidth = '0';
    return;
  }
  const scroll = s.host.scrollTop;
  const angle = (data.rotation + s.page.rotation) % 360;
  const width = angle % 180 ? data.height : data.width,
    height = angle % 180 ? data.width : data.height;
  const scale = Math.min(1.6, (s.host.clientWidth - 42) / width);
  Object.assign(s, { scale, width: data.width, height: data.height });
  if (reset) {
    s.host.replaceChildren();
    s.fields.clear();
    s.active = null;
    s.stack = document.createElement('div');
    s.stack.className = 'sheetStack';
    s.stack.style.width = width * scale + 'px';
    s.host.append(s.stack);
  }
  while (s.stack.children.length > data.images.length) s.stack.lastElementChild.remove();
  const layers = [];
  data.images.forEach((png, i) => {
    let sheet = s.stack.children[i];
    if (!sheet) {
      sheet = document.createElement('div');
      sheet.className = 'flowSheet';
      sheet.innerHTML = '<img alt=""><div class="flowLayer"></div>';
      s.stack.append(sheet);
      const layer = sheet.lastElementChild;
      layer.dataset.page = i;
      layer.ondblclick = (e) => insertParagraph(s, layer, e);
    }
    const img = sheet.firstElementChild,
      layer = sheet.querySelector('.flowLayer');
    Object.assign(sheet.style, { width: width * scale + 'px', height: height * scale + 'px' });
    Object.assign(img.style, {
      transform: 'translate(-50%,-50%) rotate(' + s.page.rotation + 'deg)',
      width: (data.rotation % 180 ? data.height : data.width) * scale + 'px',
    });
    Object.assign(layer.style, {
      transform: 'translate(-50%,-50%) rotate(' + angle + 'deg)',
      width: data.width * scale + 'px',
      height: data.height * scale + 'px',
    });
    img.src = 'data:image/png;base64,' + png;
    layers.push(layer);
    if (!i) {
      sheet.id = 'sheet';
      sheet.classList.add('editing');
    }
    sheet.dataset.width = width;
    renderMarks(sheet, i);
  });
  const keep = new Set();
  for (const b of data.blocks) {
    const field = s.fields.get(b.id) || makeField(s, b);
    keep.add(b.id);
    s.fields.set(b.id, field);
    const layer = layers[b.sheet];
    const focused = field === document.activeElement;
    if (!focused) field.value = b.text;
    if (field.parentElement !== layer) {
      layer.append(field);
      if (focused) field.focus({ preventScroll: true });
    }
    positionField(s, b, field);
    if (b.lastSheet > b.sheet) {
      field.title = '此段跨页，点击段落开头可编辑全文';
    }
  }
  for (const [id, field] of s.fields) {
    if (!keep.has(id)) {
      field.remove();
      s.fields.delete(id);
    }
  }
  if (s.refocus) {
    const { id, start, end } = s.refocus;
    s.refocus = null;
    const field = s.fields.get(id);
    if (field) {
      field.focus({ preventScroll: true });
      field.setSelectionRange(start, end);
    }
  }
  s.host.scrollTop = scroll;
  $('#flowStatus').classList.remove('warning');
  $('#flowStatus').textContent =
    (s.page.flow.length ? '已修改 ' + s.page.flow.length + ' 处' : '原页编辑') +
    (data.images.length > 1 ? ' · 新增 ' + (data.images.length - 1) + ' 页' : '');
  const lost = s.page.marks.filter((m) => m.type === 'signature' && m.sheet >= data.images.length);
  if (lost.length) {
    $('#flowStatus').classList.add('warning');
    $('#flowStatus').textContent = '签名所在的续页已移除，请撤销正文修改或';
    const discard = document.createElement('button');
    discard.className = 'link';
    discard.textContent = '删除失去位置的签名';
    discard.onclick = () => {
      s.page.marks = s.page.marks.filter((m) => !lost.includes(m));
      paintDocument(s, data, false);
    };
    $('#flowStatus').append(discard);
  }
  if (!s.active)
    $('#tip').textContent =
      (data.blocks.length ? '点击正文插入或删除文字，Enter 换行。' : '本页未检测到可编辑文字。') +
      '双击空白处可插入独立段落。';
  flowTools(s);
}
async function drawFlow(p, seq, initial) {
  session?.request?.abort();
  p.flow ??= [];
  const s = (session = { page: p, host: $('.canvas'), seq, fields: new Map() });
  s.host.classList.add('flowHost');
  $('#tip').textContent = '正在加载可编辑段落…';
  flowTools(s);
  const data = initial || (await composePage(p));
  if (!activeFlow(s)) return;
  paintDocument(s, data, true);
}
stage.addEventListener('change', (e) => {
  if (e.target.id === 'pt') flowAction('size', +e.target.value);
  if (e.target.id === 'ink') flowAction('color', e.target.value);
});
