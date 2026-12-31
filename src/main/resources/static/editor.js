'use strict';

function editorForm() {
  return `<div class="tools page-tools">
    ${button('blank', '插入空白页', 'secondary', 'add')}
    ${button('rotate', '旋转', 'secondary', 'rotate')}
    ${action('prev', '前移一页', 'up') + action('next', '后移一页', 'down') + button('delete', '删除页')}
    <div class="spacer"></div><span id="flowStatus" class="preserve" role="status"></span></div>
    <div class="tools edit-tools">${button('body', '编辑正文', 'secondary on', 'edit') + button('text', '添加标注', 'secondary', 'text') + button('highlight', '高亮', 'secondary', 'highlight') + button('signature', '添加签名', 'secondary', 'signature')}
    <div class="tools" id="formatBar">
      <select id="pt" aria-label="段落字号">${[8, 9, 10, 11, 12, 14, 16, 18, 20, 22, 24, 28, 32, 36, 48].map((n) => `<option value="${n}">${n} pt</option>`).join('')}</select>
      <button id="bold" class="secondary" aria-label="段落加粗" title="加粗 Ctrl+B" data-do="bold"><b>B</b></button>
      <button id="italic" class="secondary" aria-label="段落斜体" title="斜体 Ctrl+I" data-do="italic"><em>I</em></button>
      <input type="color" aria-label="段落颜色" id="ink" value="#000000">
      ${action('flowUndo', '撤销正文修改', 'undo') + button('flowRedo', '重做') + button('revert', '还原本段')}
    </div>
    <input hidden type="text" id="note" placeholder="输入文字后点击页面" maxlength="1000" aria-label="标注文字">
    <select hidden id="font" aria-label="字号">${[10, 12, 14, 16, 18, 24, 32, 48].map((n) => `<option ${n === 16 ? 'selected' : ''}>${n}</option>`).join('')}</select>
    <input hidden type="color" id="color" value="#215bf3" aria-label="标注颜色">
    ${action('undo', '撤销本页最后一处标注', 'undo')}</div>
    <p id="tip">点击正文输入，按 Enter 换行，双击空白处插入段落。</p>
    <div class="editor"><div class="pages"></div><div class="canvas"></div></div>`;
}

function positionHighlight(el, mark) {
  Object.assign(el.style, {
    left: mark.x * 100 + '%',
    top: mark.y * 100 + '%',
    width: mark.w * 100 + '%',
    height: mark.h * 100 + '%',
  });
}

function renderMarks(sheet = $('#sheet'), index = 0) {
  if (!sheet) return;
  const marks = pages[current].marks;
  sheet.querySelectorAll('.mark').forEach((e) => e.remove());
  for (const m of marks) {
    if ((m.sheet ?? 0) !== index) continue;
    if (m.type === 'signature') {
      signatures.mount(sheet, m);
      continue;
    }
    const el = document.createElement('span');
    el.className = 'mark';
    if (m.type === 'highlight') {
      el.style.background = m.color;
      el.style.opacity = 0.36;
      positionHighlight(el, m);
    } else {
      el.style.left = m.x * 100 + '%';
      el.style.top = m.y * 100 + '%';
      el.style.fontSize = (m.size * sheet.clientWidth) / Number(sheet.dataset.width) + 'px';
      el.style.color = m.color;
      el.textContent = m.text;
    }
    sheet.append(el);
  }
}
async function drawPage(initial = null) {
  const seq = ++previewSeq,
    p = pages[current];
  $('#formatBar').hidden = mode !== 'body';
  $('#flowStatus').textContent = '';
  $('.pages').innerHTML = pages
    .map((pg, i) =>
      button(
        'page',
        i + 1 + ' · ' + (pg.page ? '原第 ' + pg.page + ' 页' : '空白页'),
        i === current ? 'on' : '',
        '',
        i
      )
    )
    .join('');
  $('.pages .on').scrollIntoView({ block: 'nearest', inline: 'nearest' });
  $('[data-do="prev"]').disabled = current === 0;
  $('[data-do="next"]').disabled = current === pages.length - 1;
  $('[data-do="delete"]').disabled = pages.length === 1;
  const canvas = $('.canvas');
  canvas.classList.toggle('flowHost', mode === 'body');
  canvas.textContent = '正在加载预览…';
  try {
    if (mode === 'body') return await drawFlow(p, seq, initial);
    const info = p.flow?.length
      ? await annotatedPreview(p)
      : p.page
        ? await preview(p.page, p.changes)
        : { width: 595, height: 842 };
    if (seq !== previewSeq || !canvas.isConnected) return;
    if ($('#workspace').hidden) {
      canvas.dataset.savedWidth = '0';
      return;
    }
    const swap = p.rotation % 180 !== 0;
    const w = swap ? info.height : info.width,
      h = swap ? info.width : info.height;
    const scale = Math.min((canvas.clientWidth - 32) / w, 1.4);
    canvas.innerHTML = `<div id="sheet" data-width="${w}" style="width:${w * scale}px;height:${h * scale}px">
      ${info.url ? `<img alt="第 ${p.page} 页" draggable="false" src="${info.url}" style="width:${info.width * scale}px;height:${info.height * scale}px;transform:translate(-50%,-50%) rotate(${p.rotation}deg)">` : ''}</div>`;
    renderMarks();
    const sheet = $('#sheet');
    const point = (e) => {
      const r = sheet.getBoundingClientRect(),
        clamp = (n) => Math.min(1, Math.max(0, n));
      return { x: clamp((e.clientX - r.left) / r.width), y: clamp((e.clientY - r.top) / r.height) };
    };
    let start, mark, highlight;
    sheet.onpointerdown = (e) => {
      if (!e.isPrimary || e.button !== 0) return;
      const color = $('#color').value;
      if (mode === 'text') {
        const text = $('#note').value;
        if (!text.trim()) {
          toast('请先输入标注文字');
          $('#note').focus();
          return;
        }
        p.marks.push({ type: mode, ...point(e), size: +$('#font').value, text, color });
      } else {
        sheet.setPointerCapture(e.pointerId);
        start = point(e);
        mark = { type: mode, ...start, w: 0, h: 0, color };
        p.marks.push(mark);
      }
      renderMarks();
      if (mark) highlight = sheet.lastElementChild;
    };
    sheet.onpointermove = (e) => {
      if (!mark || !e.isPrimary) return;
      const { x, y } = point(e);
      Object.assign(mark, {
        x: Math.min(start.x, x),
        y: Math.min(start.y, y),
        w: Math.abs(x - start.x),
        h: Math.abs(y - start.y),
      });
      // Only move the active rectangle. Recreating every signature here disrupts dragging.
      positionHighlight(highlight, mark);
    };
    sheet.onpointerup = sheet.onpointercancel = () => {
      if (mark && (!mark.w || !mark.h)) {
        p.marks.pop();
        renderMarks();
        toast('按住并拖动以高亮区域');
      }
      mark = null;
    };
  } catch (e) {
    if (seq !== previewSeq) return;
    if (canvas.querySelector('#sheet')) $('#tip').textContent = '无法定位原文，可切换到添加文字。';
    else canvas.textContent = e.message;
  }
}

function setEditMode(next) {
  mode = next;
  for (const name of ['body', 'text', 'highlight']) {
    const button = $('[data-do="' + name + '"]');
    button.classList.toggle('on', name === mode);
    button.setAttribute('aria-pressed', name === mode);
  }
  $('#color').hidden = $('[data-do="undo"]').hidden = mode === 'body';
  $('#color').value = mode === 'text' ? '#215bf3' : '#ffdc26';
  $('#note').hidden = $('#font').hidden = mode !== 'text';
  $('#tip').textContent = {
    text: '输入文字后，点击页面放置文字。',
    highlight: '拖动选择高亮区域。高亮无法遮盖敏感信息。',
    body: '点击正文输入，按 Enter 换行，双击空白处插入段落。',
  }[mode];
  const canvas = $('.canvas'),
    scroll = canvas.scrollTop;
  return drawPage().then(() => {
    if (canvas.isConnected) canvas.scrollTop = scroll;
  });
}
