/**
 * One screen that becomes a television, a computer, a tablet and a phone as the page scrolls,
 * lighting the room with what it shows. Left alone on short screens and with reduced motion.
 */
const FORMS = [
  { ratio: 16 / 9, bezel: 8, radius: 14, foot: 1 },
  { ratio: 16 / 10, bezel: 12, radius: 18, foot: 1 },
  { ratio: 2560 / 1490, bezel: 20, radius: 36, foot: 0 },
  { ratio: 1220 / 2545, bezel: 8, radius: 30, foot: 0 },
];

const mix = (a: number, b: number, t: number) => a + (b - a) * t;

const clamp = (x: number) => Math.min(1, Math.max(0, x));

/** Holds each form for a while, then changes. */
function ease(t: number) {
  const x = clamp((t - 0.2) / 0.6);
  return x * x * (3 - 2 * x);
}

const section = document.querySelector<HTMLElement>('[data-shapes]');
const morph = section?.querySelector<HTMLElement>('[data-morph]');
const device = morph?.querySelector<HTMLElement>('[data-device]');
const glow = morph?.querySelector<HTMLElement>('[data-glow]');

if (section && morph && device && glow) {
  const screen = [...device.querySelectorAll<HTMLElement>('[data-layer]')];
  const light = [...glow.querySelectorAll<HTMLElement>('[data-layer]')];
  const items = [...section.querySelectorAll<HTMLElement>('[data-shape]')];
  const buttons = [...section.querySelectorAll<HTMLButtonElement>('[data-go]')];
  const roomy = matchMedia('(prefers-reduced-motion: no-preference) and (min-height: 40rem)');
  const last = FORMS.length - 1;
  let queued = false;

  const travel = () => section.offsetHeight - window.innerHeight;

  const draw = () => {
    queued = false;
    if (!roomy.matches) return;
    const progress = Math.min(1, Math.max(0, -section.getBoundingClientRect().top / Math.max(1, travel())));
    const at = progress * last;
    const from = Math.min(last - 1, Math.floor(at));
    const t = ease(at - from);
    const [a, b] = [FORMS[from]!, FORMS[from + 1]!];

    const size = (form: (typeof FORMS)[number]) => {
      const width = Math.min(morph.clientWidth * 0.96, morph.clientHeight * 0.92 * form.ratio);
      return { width, height: width / form.ratio };
    };
    const [start, end] = [size(a), size(b)];
    morph.style.setProperty('--w', `${mix(start.width, end.width, t)}px`);
    morph.style.setProperty('--h', `${mix(start.height, end.height, t)}px`);
    morph.style.setProperty('--bezel', `${mix(a.bezel, b.bezel, t)}px`);
    morph.style.setProperty('--radius', `${mix(a.radius, b.radius, t)}px`);
    morph.style.setProperty('--foot', `${mix(a.foot, b.foot, t)}`);

    const current = t < 0.5 ? from : from + 1;
    // Pictures are stacked in order, each on its own background: every one up to the current is lit, so
    // the next fades in over the last without the screen ever dimming.
    for (const layers of [screen, light]) {
      layers.forEach((layer, i) => (layer.style.opacity = i <= current ? '1' : '0'));
    }
    items.forEach((item, i) => item.classList.toggle('is-current', i === current));
    buttons.forEach((button, i) => button.setAttribute('aria-pressed', String(i === current)));
  };

  const queue = () => {
    if (!queued) {
      queued = true;
      requestAnimationFrame(draw);
    }
  };

  // Where the reader is, as a section and how far into it, noted while the window keeps its size.
  const blocks = [...document.querySelectorAll<HTMLElement>('main > section')];
  let size = `${innerWidth}x${innerHeight}`;
  let place: { block: HTMLElement; share: number } | null = null;
  const note = () => {
    if (size !== `${innerWidth}x${innerHeight}`) return;
    const block = blocks.filter((b) => b.getBoundingClientRect().top <= 80).pop();
    const box = block?.getBoundingClientRect();
    place = block && box ? { block, share: (80 - box.top) / box.height } : null;
  };
  const arrange = () => {
    section.classList.toggle('is-morphing', roomy.matches);
    if (place) {
      const box = place.block.getBoundingClientRect();
      window.scrollBy({ top: box.top - 80 + place.share * box.height, behavior: 'instant' });
    }
    size = `${innerWidth}x${innerHeight}`;
    draw();
  };

  buttons.forEach((button, i) =>
    button.addEventListener('click', () => {
      const top = section.getBoundingClientRect().top + window.scrollY;
      window.scrollTo({ top: top + (travel() * i) / last, behavior: 'smooth' });
    }),
  );
  window.addEventListener('scroll', () => (note(), queue()), { passive: true });
  window.addEventListener('resize', arrange);
  roomy.addEventListener('change', arrange);
  arrange();
  // The browser may have jumped to the section before it took its full height.
  if (location.hash === '#appareils') section.scrollIntoView({ behavior: 'instant' });
}
