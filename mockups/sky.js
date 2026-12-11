const get = id => document.getElementById(id);
const cameraProfiles = {
  single: ['1× · Основная'],
  multiple: ['1× · Основная', '0,6× · Сверхширокая', '3× · Теле', '10× · Теле', 'Фронтальная']
};
let profile = 'multiple';
let lens = 0;
function showLenses(open) {
  get('lens-sheet').hidden = !open;
  get('open-lenses').setAttribute('aria-expanded', open);
}
function renderLenses() {
  document.querySelectorAll('[data-camera-profile]').forEach(button =>
    button.setAttribute('aria-pressed', button.dataset.cameraProfile === profile));
  const cameras = cameraProfiles[profile];
  get('open-lenses').textContent = cameras[lens] + ' ⌄';
  get('settings-lens').textContent = cameras[lens];
  get('lenses').replaceChildren(...cameras.map((name, index) => {
    const button = document.createElement('button');
    button.className = 'lens';
    button.textContent = name + (lens === index ? ' ✓' : '');
    button.setAttribute('aria-pressed', lens === index);
    button.onclick = () => { lens = index; renderLenses(); showLenses(false); get('open-lenses').focus(); };
    return button;
  }));
}
document.querySelectorAll('[data-camera-profile]').forEach(button => {
  button.onclick = () => { profile = button.dataset.cameraProfile; lens = 0; renderLenses(); };
});
get('open-lenses').onclick = () => showLenses(get('lens-sheet').hidden);
get('close-lenses').onclick = () => { showLenses(false); get('open-lenses').focus(); };
document.querySelectorAll('[data-jump]').forEach(button => {
  button.onclick = () => {
    const target = button.dataset.jump;
    if (target === 'open-lenses' && button.classList.contains('setting-row')) showLenses(true);
    get(target).scrollIntoView({block: 'nearest', behavior: 'smooth'});
  };
});
get('show-guides').onchange = event => {
  document.querySelector('.corners').hidden = !event.target.checked;
};
get('theme').onchange = event => document.body.classList.toggle('dark', event.target.value === 'dark');

let nextId = 0;
const newPage = () => ({ id: ++nextId, turn: 0, crop: false, filter: 'original' });
const pages = [newPage(), newPage()];
let index = 0;
const documentTemplate = get('document');
document.querySelector('.view .paper').append(documentTemplate.content.cloneNode(true));
get('current-paper').append(documentTemplate.content.cloneNode(true));
const filters = [...document.querySelectorAll('[data-filter]')];
function move(from, to) {
  if (from < 0 || from >= pages.length || to < 0 || to >= pages.length || from === to) return;
  const [page] = pages.splice(from, 1);
  pages.splice(to, 0, page);
  index = to;
  renderPages();
  get('pages-strip').children[to].focus();
}
function renderPages() {
  const page = pages[index];
  const paper = get('current-paper');
  paper.hidden = !page;
  get('empty').hidden = !!page;
  get('open-pages').querySelector('span').textContent = pages.length;
  get('open-pages').setAttribute('aria-label', 'Открыть страницы: ' + pages.length);
  ['rotate','crop','remove','more','share','save','disk'].forEach(id => { get(id).disabled = !page; });
  if (!page) showExportMenu(false);
  get('left').disabled = !page || index === 0;
  get('right').disabled = !page || index + 1 === pages.length;
  filters.forEach(button => {
    button.disabled = !page;
    button.setAttribute('aria-pressed', page?.filter === button.dataset.filter);
  });
  if (page) {
    get('crop').setAttribute('aria-pressed', page.crop);
    paper.style.setProperty('--turn', page.turn * 90 + 'deg');
    paper.style.setProperty('--scale', page.turn % 2 ? '.75' : '1');
    paper.style.clipPath = page.crop ? 'inset(5%)' : '';
    paper.style.filter = ({ original: '', enhance: 'contrast(1.3)', mono: 'grayscale(1) contrast(1.35)' })[page.filter];
    paper.querySelector('small').textContent = 'ПРИЛОЖЕНИЕ К ДОГОВОРУ · ' + page.id;
  }
  get('pages-strip').replaceChildren(...pages.map((item, position) => {
    const button = document.createElement('button');
    button.textContent = position + 1;
    button.draggable = true;
    button.setAttribute('aria-label', 'Страница ' + (position + 1));
    button.setAttribute('aria-pressed', position === index);
    button.onclick = () => { index = position; renderPages(); get('pages-strip').children[position].focus(); };
    button.ondragstart = event => event.dataTransfer.setData('text/plain', String(position));
    button.ondragover = event => event.preventDefault();
    button.ondrop = event => {
      event.preventDefault();
      const source = event.dataTransfer.getData('text/plain');
      if (/^\d+$/.test(source)) move(Number(source), position);
    };
    return button;
  }));
}
function addPage() { pages.push(newPage()); index = pages.length - 1; renderPages(); }
get('shutter').onclick = addPage;
get('import').onclick = () => { addPage(); get('pages').scrollIntoView({behavior:'smooth'}); };
get('add-page').onclick = () => get('open-lenses').scrollIntoView({block:'nearest',behavior:'smooth'});
get('rotate').onclick = () => { pages[index].turn = (pages[index].turn + 1) % 4; renderPages(); };
get('crop').onclick = () => { pages[index].crop = !pages[index].crop; renderPages(); };
get('remove').onclick = () => { pages.splice(index, 1); index = Math.max(0, Math.min(index, pages.length - 1)); renderPages(); };
get('left').onclick = () => move(index, index - 1);
get('right').onclick = () => move(index, index + 1);
filters.forEach(button => { button.onclick = () => { pages[index].filter = button.dataset.filter; renderPages(); }; });
function showExportMenu(open) {
  get('export-menu').hidden = !open;
  get('more').setAttribute('aria-expanded', open);
}
get('more').onclick = () => showExportMenu(get('export-menu').hidden);
document.addEventListener('click', event => {
  if (!get('export-more').contains(event.target)) showExportMenu(false);
});
document.addEventListener('keydown', event => {
  if (event.key === 'Escape' && !get('export-menu').hidden) {
    showExportMenu(false);
    get('more').focus();
  }
});
const exportLabels = {save:'Сохранить PDF', share:'Поделиться', disk:'Яндекс Диск'};
Object.entries(exportLabels).forEach(([id, label]) => {
  get(id).onclick = () => {
    if (id !== 'save') {
      showExportMenu(false);
      get('more').focus();
    }
    get('result-title').textContent = label;
    get('result-copy').textContent = 'Документ.pdf · ' + pages.length + ' стр.';
    get('result').showModal();
  };
});
renderLenses();
renderPages();

const leftArrow = 'M19 12H5m7-7-7 7 7 7';
const icons = {
  left: leftArrow,
  right: 'M5 12h14m-7-7 7 7-7 7',
  rotate: 'M20 10a8 8 0 1 0-2 8m2-14v6h-6',
  crop: 'M7 3v14h14M3 7h14v14',
  remove: 'M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v5m4-5v5',
  import: 'M4 5h16v14H4zM4 16l5-5 4 4 2-2 5 5M15 9h.01',
  close: 'm6 6 12 12M18 6 6 18',
  add: 'M12 5v14M5 12h14',
  settings: 'M4 7h16M4 17h16M8 4v6m8 4v6'
};
function applyIcon(button, path) {
  const ns = 'http://www.w3.org/2000/svg';
  const svg = document.createElementNS(ns, 'svg');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('aria-hidden', 'true');
  const shape = document.createElementNS(ns, 'path');
  shape.setAttribute('d', path);
  svg.append(shape);
  button.replaceChildren(svg);
  button.classList.add('icon-button');
}
for (const id of ['left', 'right', 'rotate', 'crop', 'remove', 'import']) {
  applyIcon(get(id), icons[id]);
}
applyIcon(get('close-lenses'), icons.close);
applyIcon(get('add-page'), icons.add);
applyIcon(document.querySelector('button[data-jump="settings"]'), icons.settings);
document.querySelectorAll('button[aria-label="К съёмке"]').forEach(button => applyIcon(button, leftArrow));
