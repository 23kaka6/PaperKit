'use strict';

// Render both input methods once, then use the same transparent bitmap in the preview and PDF.
const signatures = (() => {
  const dialog = $('#signatureDialog'),
    pad = $('#signPad'),
    name = $('#signName');
  const ctx = pad.getContext('2d', { willReadFrequently: true });
  const colors = [...dialog.querySelectorAll('[data-ink]')];
  const faces = {
    script: 'italic 210px "Segoe Script","Snell Roundhand","STXingkai","KaiTi",cursive',
    serif: '196px "KaiTi","STKaiti","Times New Roman",serif',
    sans: '184px "Microsoft YaHei","PingFang SC",Arial,sans-serif',
  };
  const clamp = (n, max) => Math.max(0, Math.min(max, n));
  const hint = '添加后可拖动定位和缩放。此签名不含数字证书。';
  let drawing = false,
    ink,
    strokes = [],
    pen = null;

  function stroke(points) {
    const first = points[0],
      end = points[points.length - 1];
    ctx.beginPath();
    ctx.moveTo(first.x, first.y);
    for (let i = 1; i < points.length; i++) {
      const a = points[i - 1],
        b = points[i];
      ctx.quadraticCurveTo(a.x, a.y, (a.x + b.x) / 2, (a.y + b.y) / 2);
    }
    ctx.lineTo(end.x + 0.01, end.y);
    ctx.stroke();
  }
  function paint() {
    ctx.clearRect(0, 0, pad.width, pad.height);
    ctx.fillStyle = ctx.strokeStyle = ink;
    ctx.lineWidth = 9;
    ctx.lineCap = ctx.lineJoin = 'round';
    if (drawing) strokes.forEach(stroke);
    else if (name.value.trim()) {
      ctx.font = faces[$('#signFont').value];
      ctx.textAlign = 'center';
      ctx.textBaseline = 'middle';
      const text = name.value.trim();
      const scale = Math.min(1, (pad.width - 120) / Math.max(ctx.measureText(text).width, 1));
      ctx.save();
      ctx.translate(pad.width / 2, pad.height / 2);
      ctx.scale(scale, scale);
      ctx.fillText(text, 0, 0);
      ctx.restore();
    }
    const empty = drawing ? !strokes.length : !name.value.trim();
    $('#signPlaceholder').hidden = !empty;
    $('#signInsert').disabled = $('#signClear').disabled = empty;
    $('#signUndo').disabled = !strokes.length;
    $('#signHint').textContent = hint;
  }
  function selectInk(button) {
    ink = button.dataset.ink;
    for (const b of colors) b.setAttribute('aria-pressed', b === button);
    paint();
  }
  function changeMode(draw) {
    drawing = draw;
    $('#signType').setAttribute('aria-pressed', !draw);
    $('#signDraw').setAttribute('aria-pressed', draw);
    $('#signFields').hidden = draw;
    $('#signUndo').hidden = !draw;
    pad.classList.toggle('drawing', draw);
    $('#signPlaceholder').textContent = draw ? '在这里按住鼠标书写，也可用手指签名' : '签名预览';
    paint();
    if (!draw) name.focus();
  }
  function open() {
    if (!$('#sheet')) return toast('请等页面预览加载完成');
    dialog.showModal();
    selectInk(colors[0]);
    changeMode(false);
  }
  dialog.onclose = () => {
    strokes = [];
    pen = null;
    name.value = '';
    $('#signFont').value = 'script';
    ctx.clearRect(0, 0, pad.width, pad.height);
  };
  colors.forEach((b) => {
    b.style.backgroundColor = b.dataset.ink;
    b.onclick = () => selectInk(b);
  });
  $('#signClose').onclick = $('#signCancel').onclick = () => dialog.close();
  $('#signType').onclick = () => changeMode(false);
  $('#signDraw').onclick = () => changeMode(true);
  name.oninput = $('#signFont').onchange = paint;
  name.onkeydown = (e) => {
    if (e.key === 'Enter' && !e.isComposing) $('#signInsert').click();
  };
  $('#signUndo').onclick = () => {
    strokes.pop();
    paint();
  };
  $('#signClear').onclick = () => {
    if (drawing) strokes = [];
    else {
      name.value = '';
      name.focus();
    }
    paint();
  };
  function point(e) {
    const r = pad.getBoundingClientRect();
    return {
      x: 5 + clamp(((e.clientX - r.left) / r.width) * (pad.width - 10), pad.width - 10),
      y: 5 + clamp(((e.clientY - r.top) / r.height) * (pad.height - 10), pad.height - 10),
    };
  }
  pad.onpointerdown = (e) => {
    if (!drawing || e.button !== 0 || !e.isPrimary) return;
    pad.setPointerCapture(e.pointerId);
    pen = e.pointerId;
    strokes.push([point(e)]);
    paint();
  };
  pad.onpointermove = (e) => {
    if (e.pointerId !== pen) return;
    const points = strokes.at(-1);
    const samples = e.getCoalescedEvents?.();
    for (const event of samples?.length ? samples : [e]) points.push(point(event));
    paint();
  };
  pad.onpointerup =
    pad.onpointercancel =
    pad.onlostpointercapture =
      (e) => {
        if (e.pointerId === pen) pen = null;
      };

  function cropped() {
    const { width: w, height: h } = pad,
      rgba = ctx.getImageData(0, 0, w, h).data;
    let left = w,
      top = h,
      right = -1,
      bottom = -1;
    for (let y = 0; y < h; y++)
      for (let x = 0; x < w; x++) {
        if (!rgba[(y * w + x) * 4 + 3]) continue;
        left = Math.min(left, x);
        right = Math.max(right, x);
        top = Math.min(top, y);
        bottom = Math.max(bottom, y);
      }
    if (right < 0) return null;
    const out = document.createElement('canvas');
    out.width = right - left + 9;
    out.height = bottom - top + 9;
    out.getContext('2d').drawImage(pad, 4 - left, 4 - top);
    return out;
  }

  $('#signInsert').onclick = () => {
    const image = cropped();
    if (!image) {
      $('#signHint').textContent = '请先输入姓名或书写签名';
      return;
    }
    const png = image.toDataURL('image/png').split(',')[1];
    if (png.length > 500000) {
      $('#signHint').textContent = '签名过大，请减少笔画后重试';
      return;
    }
    const host = $('.canvas'),
      sheets = [...host.querySelectorAll('.flowSheet,#sheet')];
    if (!sheets.length) {
      $('#signHint').textContent = '请等页面预览加载完成';
      return;
    }
    const bounds = host.getBoundingClientRect();
    const visible = (el) =>
      Math.min(el.getBoundingClientRect().bottom, bounds.bottom) -
      Math.max(el.getBoundingClientRect().top, bounds.top);
    const sheet = sheets.reduce((a, b) => (visible(b) > visible(a) ? b : a));
    const r = sheet.getBoundingClientRect(),
      ratio = image.width / image.height;
    const scale = r.width / Number(sheet.dataset.width);
    const width = Math.min(r.width * 0.32, r.height * 0.085 * ratio, 140 * scale, 26 * scale * ratio);
    const w = width / r.width,
      h = width / ratio / r.height;
    const mid = (Math.max(r.top, bounds.top) + Math.min(r.bottom, bounds.bottom)) / 2;
    const m = {
      type: 'signature',
      x: (1 - w) / 2,
      y: clamp((mid - r.top) / r.height - h / 2, 1 - h),
      w,
      h,
      png,
      sheet: sheets.indexOf(sheet),
    };
    pages[current].marks.push(m);
    dialog.close();
    const el = mount(sheet, m);
    el.focus({ preventScroll: true });
    el.scrollIntoView({ block: 'nearest', inline: 'nearest' });
    $('#tip').textContent = '拖动签名调整位置，拖右下角缩放，方向键微调，Delete 删除。';
  };

  function mount(sheet, m) {
    const el = document.createElement('div');
    el.className = 'mark signature';
    el.tabIndex = 0;
    el.setAttribute('aria-label', '签名，方向键移动，Delete 删除');
    el.innerHTML =
      '<img draggable="false" alt="签名"><button class="signRemove" aria-label="删除签名" title="删除签名">' +
      icon('x') +
      '</button><span class="signResize" title="拖动缩放" aria-hidden="true"></span>';
    el.firstChild.src = 'data:image/png;base64,' + m.png;
    const remove = el.querySelector('.signRemove');
    function position() {
      Object.assign(el.style, {
        left: m.x * 100 + '%',
        top: m.y * 100 + '%',
        width: m.w * 100 + '%',
        height: m.h * 100 + '%',
      });
      el.classList.toggle('nearTop', m.y * sheet.clientHeight < 26);
      el.classList.toggle('nearRight', (1 - m.x - m.w) * sheet.clientWidth < 14);
    }
    function move(x, y) {
      m.x = clamp(x, 1 - m.w);
      m.y = clamp(y, 1 - m.h);
      position();
    }
    function erase() {
      const marks = pages[current].marks,
        index = marks.indexOf(m);
      if (index >= 0) marks.splice(index, 1);
      el.remove();
    }
    remove.onclick = erase;
    el.onkeydown = (e) => {
      if (e.key === 'Delete' || e.key === 'Backspace') {
        e.preventDefault();
        erase();
        return;
      }
      if (e.key === 'Escape') {
        e.target.blur();
        return;
      }
      const delta = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowDown: [0, 1], ArrowUp: [0, -1] }[e.key];
      if (!delta) return;
      e.preventDefault();
      const step = e.shiftKey ? 10 : 1;
      move(m.x + (step * delta[0]) / sheet.clientWidth, m.y + (step * delta[1]) / sheet.clientHeight);
    };
    let drag, frame;
    const host = sheet.closest('.canvas');
    function followPointer() {
      frame = null;
      if (!drag || !el.isConnected) return;
      const bounds = host.getBoundingClientRect();
      const speed =
        clamp((drag.clientY - bounds.bottom + 38) / 3, 16) - clamp((bounds.top + 38 - drag.clientY) / 3, 16);
      const before = host.scrollTop;
      if (speed) {
        const r = sheet.getBoundingClientRect();
        // Keep the current sheet in view, even if the edit spans several sheets.
        host.scrollTop +=
          speed > 0
            ? Math.min(speed, Math.max(0, r.bottom - bounds.bottom + 8))
            : Math.max(speed, Math.min(0, r.top - bounds.top - 8));
      }
      const r = sheet.getBoundingClientRect();
      move(
        drag.x + (drag.clientX - r.left - drag.dx) / r.width,
        drag.y + (drag.clientY - r.top - drag.dy) / r.height
      );
      if (before !== host.scrollTop) frame = requestAnimationFrame(followPointer);
    }
    el.onpointerdown = (e) => {
      e.stopPropagation();
      if (!e.isPrimary || e.button !== 0 || remove.contains(e.target)) return;
      e.preventDefault();
      el.focus({ preventScroll: true });
      el.setPointerCapture(e.pointerId);
      const rect = sheet.getBoundingClientRect();
      drag = {
        id: e.pointerId,
        x: m.x,
        y: m.y,
        w: m.w,
        h: m.h,
        dx: e.clientX - rect.left,
        dy: e.clientY - rect.top,
        resize: e.target.classList.contains('signResize'),
      };
    };
    el.onpointermove = (e) => {
      if (!drag || drag.id !== e.pointerId) return;
      if (!drag.resize) {
        drag.clientX = e.clientX;
        drag.clientY = e.clientY;
        if (!frame) followPointer();
        return;
      }
      const rect = sheet.getBoundingClientRect();
      const dx = (e.clientX - rect.left - drag.dx) / rect.width,
        dy = (e.clientY - rect.top - drag.dy) / rect.height;
      const scale =
        Math.abs(dx * rect.width) > Math.abs(dy * rect.height) ? 1 + dx / drag.w : 1 + dy / drag.h;
      const min = Math.min(32 / (drag.w * rect.width), 22 / (drag.h * rect.height));
      const k = Math.min(Math.max(min, scale), (1 - m.x) / drag.w, (1 - m.y) / drag.h);
      m.w = drag.w * k;
      m.h = drag.h * k;
      position();
    };
    el.onpointerup =
      el.onlostpointercapture =
      el.onpointercancel =
        (e) => {
          if (drag?.id !== e.pointerId) return;
          cancelAnimationFrame(frame);
          frame = null;
          if (e.type === 'pointerup' && !drag.resize && drag.clientX !== undefined) {
            const r = sheet.getBoundingClientRect();
            move(
              drag.x + (e.clientX - r.left - drag.dx) / r.width,
              drag.y + (e.clientY - r.top - drag.dy) / r.height
            );
          }
          drag = null;
        };
    sheet.append(el);
    position();
    return el;
  }
  return { open, mount };
})();
