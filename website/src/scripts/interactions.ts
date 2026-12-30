/** Menu, device tabs, gallery viewer and the highlight of the visitor's own platform. */

const all = <T extends Element>(selector: string, root: ParentNode = document) => [...root.querySelectorAll<T>(selector)];
const one = <T extends Element>(selector: string, root: ParentNode = document) => root.querySelector<T>(selector);

function setUpMenu() {
  const button = one<HTMLButtonElement>('[data-menu-button]');
  const menu = one<HTMLElement>('#site-menu');
  if (!button || !menu) return;
  const set = (open: boolean) => {
    button.setAttribute('aria-expanded', String(open));
    menu.classList.toggle('is-open', open);
  };
  button.hidden = false;
  document.documentElement.classList.add('has-menu');
  button.addEventListener('click', () => set(button.getAttribute('aria-expanded') !== 'true'));
  menu.addEventListener('click', (event) => {
    if ((event.target as Element).closest('a')) set(false);
  });
  document.addEventListener('keydown', (event) => {
    if (event.key === 'Escape' && button.getAttribute('aria-expanded') === 'true') {
      set(false);
      button.focus();
    }
  });
}

function setUpTabs() {
  const root = one<HTMLElement>('[data-tabs]');
  const list = root && one<HTMLElement>('[data-tablist]', root);
  if (!root || !list) return;
  const tabs = all<HTMLButtonElement>('[data-tab]', list);
  const panels = all<HTMLElement>('[data-panel]', root);

  const select = (id: string) => {
    for (const tab of tabs) {
      const selected = tab.dataset['tab'] === id;
      tab.setAttribute('aria-selected', String(selected));
      tab.tabIndex = selected ? 0 : -1;
    }
    for (const panel of panels) panel.hidden = panel.dataset['panel'] !== id;
  };

  // The roles arrive with the script: without it, the four panels are plain content.
  list.setAttribute('role', 'tablist');
  list.setAttribute('aria-label', 'Appareils');
  for (const tab of tabs) {
    tab.setAttribute('role', 'tab');
    tab.addEventListener('click', () => select(tab.dataset['tab']!));
  }
  for (const panel of panels) {
    panel.setAttribute('role', 'tabpanel');
    panel.setAttribute('aria-labelledby', `tab-${panel.dataset['panel']}`);
  }
  list.addEventListener('keydown', (event) => {
    const current = tabs.indexOf(document.activeElement as HTMLButtonElement);
    const moves: Record<string, number> = { ArrowRight: current + 1, ArrowLeft: current - 1, Home: 0, End: tabs.length - 1 };
    const next = moves[event.key];
    if (current < 0 || next === undefined) return;
    event.preventDefault();
    const tab = tabs[(next + tabs.length) % tabs.length]!;
    select(tab.dataset['tab']!);
    tab.focus();
  });
  list.hidden = false;
  const agent = navigator.userAgent;
  select(/Windows/.test(agent) ? 'windows' : /Android/.test(agent) ? (/Mobile/.test(agent) ? 'phone' : 'tablet') : 'tv');
}

function setUpGallery() {
  const dialog = one<HTMLDialogElement>('[data-lightbox]');
  const links = all<HTMLAnchorElement>('[data-gallery] a');
  if (!dialog || !links.length || typeof dialog.showModal !== 'function') return;
  const image = one<HTMLImageElement>('[data-lightbox-image]', dialog)!;
  const view = one<HTMLElement>('[data-lightbox-view]', dialog)!;
  const caption = one<HTMLElement>('[data-lightbox-caption]', dialog)!;
  const count = one<HTMLElement>('[data-lightbox-count]', dialog)!;
  const zoom = one<HTMLButtonElement>('[data-lightbox-zoom]', dialog)!;
  let index = 0;

  const setZoom = (on: boolean) => {
    view.classList.toggle('is-zoomed', on);
    zoom.setAttribute('aria-pressed', String(on));
    view.scrollTo(0, 0);
    // The arrows now move around the picture, so the picture takes the focus.
    if (on) view.focus();
  };
  const show = (to: number) => {
    index = (to + links.length) % links.length;
    const link = links[index]!;
    setZoom(false);
    image.src = link.href;
    image.alt = one<HTMLImageElement>('img', link)?.alt ?? '';
    caption.textContent = link.dataset['caption'] ?? '';
    count.textContent = `${index + 1} sur ${links.length}`;
  };

  links.forEach((link, at) =>
    link.addEventListener('click', (event) => {
      if (event.ctrlKey || event.metaKey || event.shiftKey || event.button !== 0) return;
      event.preventDefault();
      show(at);
      dialog.showModal();
      document.documentElement.classList.add('is-locked');
    }),
  );
  dialog.addEventListener('close', () => {
    document.documentElement.classList.remove('is-locked');
    links[index]?.focus();
  });
  one('[data-lightbox-close]', dialog)!.addEventListener('click', () => dialog.close());
  one('[data-lightbox-previous]', dialog)!.addEventListener('click', () => show(index - 1));
  one('[data-lightbox-next]', dialog)!.addEventListener('click', () => show(index + 1));
  zoom.addEventListener('click', () => setZoom(zoom.getAttribute('aria-pressed') !== 'true'));
  image.addEventListener('click', () => setZoom(zoom.getAttribute('aria-pressed') !== 'true'));
  dialog.addEventListener('keydown', (event) => {
    // Zoomed, the arrows move around the picture instead.
    if (view.classList.contains('is-zoomed')) return;
    if (event.key === 'ArrowLeft') show(index - 1);
    if (event.key === 'ArrowRight') show(index + 1);
  });

  let swipeFrom: number | null = null;
  view.addEventListener('pointerdown', (event) => (swipeFrom = event.pointerType === 'mouse' ? null : event.clientX));
  view.addEventListener('pointercancel', () => (swipeFrom = null));
  // After a pinch, a sideways drag looks around the picture: hand it back to the browser.
  const pinched = () => (window.visualViewport?.scale ?? 1) > 1.01;
  window.visualViewport?.addEventListener('resize', () => view.classList.toggle('is-pinched', pinched()));
  view.addEventListener('pointerup', (event) => {
    const distance = swipeFrom === null ? 0 : event.clientX - swipeFrom;
    swipeFrom = null;
    if (!view.classList.contains('is-zoomed') && !pinched() && Math.abs(distance) > 60) show(index + (distance < 0 ? 1 : -1));
  });
}

/** The visitor's own platform comes first in the hero. */
function highlightPlatform() {
  const agent = navigator.userAgent;
  const platform = /Android/.test(agent) ? 'android' : /Windows/.test(agent) ? 'windows' : null;
  if (!platform) return;
  const other = platform === 'android' ? 'windows' : 'android';
  one(`.hero [data-download="${other}"]`)?.classList.add('secondary');
}

setUpMenu();
setUpTabs();
setUpGallery();
highlightPlatform();
