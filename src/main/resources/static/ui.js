'use strict';
const $ = (selector) => document.querySelector(selector);
const esc = (text) =>
  String(text)
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;');
const paths = {
  work: 'M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z',
  history: 'M3 12a9 9 0 1 0 2.64-6.36L3 8m0-5v5h5M12 7v5l3 2',
  upload: 'M12 16V3m-5 5 5-5 5 5M4 14v4q0 2 2 2h12q2 0 2-2v-4',
  arrow: 'M5 12h14m-6-6 6 6-6 6',
  back: 'M20 12H4m6 6-6-6 6-6',
  text: 'M4 7V4h16v3M12 4v16m-4 0h8',
  highlight: 'M4 16l5 4 12-13-5-5zM3 21h7M9 11l5 5',
  signature: 'M3 17c5-3 12-14 8-14S3 21 9 17l6-6c-3 7 1 6 3 3 0 2 1 2 3 2M3 21h18',
  zoom: 'M17 17l5 5M18 10a8 8 0 1 1-16 0 8 8 0 1 1 16 0M6 10h8m-4-4v8',
  convert: 'M3 7h17l-4-4m5 14H4l4 4M20 7l-4 4M4 17l4-4',
  merge: 'M6 21v-5c0-4 6-3 6-8V3m6 18v-5c0-4-6-3-6-8M8 7l4-4 4 4',
  split: 'M12 21v-5c0-4-7-4-7-9V3m7 13c0-4 7-4 7-9V3M2 6l3-3 3 3m8 0 3-3 3 3',
  edit: 'M12 4H5a2 2 0 0 0-2 2v13q0 2 2 2h13q2 0 2-2v-6M11 12l9-9 2 2-9 9-4 1z',
  help: 'M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M9 9a3 3 0 1 1 5 2.25Q12 12 12 14m0 3v.1',
  lock: 'M5 10h14v11H5zM8 10V7a4 4 0 0 1 8 0v3m-4 5v2',
  shield: 'M12 2 4 5v6q0 7 8 11 8-4 8-11V5zM8.5 12l2.5 2.5 5-5',
  up: 'm5 15 7-7 7 7',
  down: 'm5 9 7 7 7-7',
  x: 'M6 6l12 12M6 18 18 6',
  add: 'M12 4v16M4 12h16',
  download: 'M12 3v12m-5-5 5 5 5-5M4 15v5h16v-5',
  check: 'M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M7 12l3 3 7-7',
  demo: 'M5 2h10l4 4v16H5zM14 2v5h5M8 11h8m-8 4h6',
  rotate: 'M20 10a8 8 0 1 0 0 6M20 4v6h-6',
  undo: 'M9 4 3 10l6 6M4 10h10q7 0 7 9',
};
function icon(name) {
  return `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="${paths[name]}"/></svg>`;
}
document.querySelectorAll('i[data-icon]').forEach((i) => (i.outerHTML = icon(i.dataset.icon)));

// One definition per format drives the picker, shortcuts and export menu.
const formats = {
  docx: {
    name: 'Word',
    tag: 'W',
    color: '#2867e9',
    accept: '.docx,.doc',
    out: '导出可编辑文档',
    in: '保留文档排版',
  },
  xlsx: {
    name: 'Excel',
    tag: 'X',
    color: '#0a9b6b',
    accept: '.xlsx,.xls',
    out: '提取表格数据',
    in: '按工作表导出',
  },
  pptx: {
    name: 'PPT',
    tag: 'P',
    color: '#f16b36',
    accept: '.pptx,.ppt',
    out: '生成演示文稿',
    in: '保留幻灯片布局',
  },
  md: {
    name: 'Markdown',
    tag: 'M↓',
    color: '#7055d9',
    accept: '.md,.markdown',
    out: '提取结构化文本',
    in: '渲染标题与表格',
  },
  pdf: { name: 'PDF', tag: 'PDF', color: '#ee4458', accept: '.pdf' },
};
const outputs = Object.keys(formats).filter((key) => key !== 'pdf');
const acceptAll = Object.values(formats)
  .map((f) => f.accept)
  .join(',');
const accepts = (name, extensions) => extensions.split(',').some((ext) => name.toLowerCase().endsWith(ext));
const kind = (file) => Object.keys(formats).find((key) => accepts(file.name, formats[key].accept));
const conversionTitle = (direction, key) =>
  direction === 'out' ? 'PDF 转 ' + formats[key].name : formats[key].name + ' 转 PDF';
const size = (file) =>
  file.size >= 1048576 ? (file.size / 1048576).toFixed(2) + ' MB' : Math.ceil(file.size / 1024) + ' KB';
let uid = 0;
function doc(k) {
  const { color, tag } = formats[k] || { color: '#ce9026', tag: 'ZIP' };
  const id = 'g' + ++uid;
  return `<svg class="doc" viewBox="0 0 48 54" aria-hidden="true" style="color:${color}">
  <defs><linearGradient id="${id}" x2=".6" y2="1"><stop stop-color="${color}" stop-opacity=".10"/><stop offset="1" stop-color="${color}" stop-opacity=".3"/></linearGradient></defs>
  <path d="M13 2h18l12 12v32q0 5-5 5H13q-5 0-5-5V7q0-5 5-5" fill="url(#${id})"/>
  <path d="M31 2v8q0 4 4 4h8Z" fill="currentColor" opacity=".65"/>
  <path d="M16 18h18M16 23h16M16 28h18" stroke="currentColor" stroke-width="2.2" opacity=".55" stroke-linecap="round"/>
  <rect x="2" y="26" width="32" height="22" rx="5" fill="currentColor"/>
  <text x="18" y="42" fill="white" font-family="Arial" font-size="${tag.length > 1 ? 13 : 16}" font-weight="bold" text-anchor="middle">${tag}</text></svg>`;
}

let timer;
function toast(msg) {
  clearTimeout(timer);
  $('#notice').textContent = msg;
  timer = setTimeout(() => ($('#notice').textContent = ''), 4800);
}
function button(action, label, cls = 'secondary', symbol = '', data = '', disabled = false) {
  return `<button class="${cls}" data-do="${action}" data-value="${data}" ${disabled ? 'disabled' : ''} aria-label="${label}" ${cls === 'icon' ? `title="${label}"` : ''}>${symbol ? icon(symbol) : ''}${cls === 'icon' ? '' : label}</button>`;
}
const action = (op, label, symbol, i = '', disabled = false) =>
  button(op, label, 'icon', symbol, i, disabled);
function fileRow(file, buttons, extra = '') {
  return `<div class="row file">${doc(kind(file))}<div class="name"><b>${esc(file.name)}</b><small>${extra}${size(file)}</small></div>${buttons}</div>`;
}
