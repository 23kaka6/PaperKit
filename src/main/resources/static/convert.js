'use strict';

function cards() {
  const directions = { all: '全部', out: 'PDF 转出', in: '转为 PDF' };
  $('#filters').innerHTML = Object.entries(directions)
    .map(([key, label]) => button('filter', label, key === filter ? 'on' : '', '', key))
    .join('');
  const groups = filter === 'all' ? ['out', 'in'] : [filter];
  $('#cards').innerHTML = groups
    .flatMap((direction) =>
      outputs.map((key) => {
        const f = formats[key];
        return `<button class="card" data-do="quick" data-value="${direction}-${key}">
      <span class="formatIcon" style="--accent:${f.color}">${doc(key)}</span>
      <span><b>${conversionTitle(direction, key)}</b><small>${f[direction]}</small></span>
      ${icon('arrow')}</button>`;
      })
    )
    .join('');
}

function conversionForm() {
  const pdf = kind(files[0]) === 'pdf';
  let form = `<div class="field"><label for="target">转换为</label><select id="target">
      ${(pdf ? outputs : ['pdf']).map((k) => `<option value="${k}" ${preset === 'out-' + k ? 'selected' : ''}>${formats[k].name} (.${k})</option>`).join('')}</select></div>`;
  if (pdf)
    form += `<div class="field" id="slideField"><label for="slides">幻灯片</label><select id="slides">
        <option value="layout">原版式 · 每页一张图片</option><option value="text">可编辑文字 · 重新排版</option></select></div>
      <div class="field" id="wordField"><label for="word">Word 排版</label><select id="word">
        <option value="layout">保留原分页</option><option value="flow">连续编辑</option></select></div>
      <div class="field" id="ocrField"><label for="ocr">文字识别</label><select id="ocr">
        <option value="auto">自动识别扫描页</option><option value="force">强制 OCR</option><option value="off">仅原生文字</option></select></div><p id="hint"></p>`;
  else
    form += `<p>${kind(files[0]) === 'md' ? '支持标题、列表、代码和基础表格，外部图片不会加载。' : engine ? '使用本机 LibreOffice 排版，字体差异可能影响分页。' : '当前使用纯文字重排，保留文本与基础表格，忽略原图和复杂布局。'}</p>`;
  return '<div class="conversion">' + form + '</div>';
}

function updateConversion() {
  const target = $('#target').value;
  const imageSlides = target === 'pptx' && $('#slides').value === 'layout';
  $('#slideField').hidden = target !== 'pptx';
  $('#wordField').hidden = target !== 'docx';
  $('#ocrField').hidden = imageSlides;
  const hints = {
    xlsx: '每页一个工作表，按识别结果分列。复杂表格请核对单元格。',
    docx:
      $('#word').value === 'flow'
        ? '按段落连续排版，标题尽量跟随下文，适合增删正文。'
        : '保留原分页和文字样式，内容可编辑。扫描页、表格和复杂图文可能重排。',
    pptx: imageSlides
      ? '每页渲染为一张幻灯片，保留视觉效果，内容无法逐字编辑。'
      : '提取文字并重新排版，复杂版式和插图不会保留。',
    md: '保留标题、段落和基础表格，导出 Markdown 文本。',
  };
  $('#hint').textContent = hints[target];
}
