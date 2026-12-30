/**
 * Loads the 3D stage over the still picture, after the page is usable. Anything that goes wrong
 * leaves the still picture in place; the download buttons never depend on it.
 */
import { chooseTier, type Signals } from '../lib/capability';

interface NetworkNavigator extends Navigator {
  deviceMemory?: number;
  connection?: { saveData?: boolean };
}

function hasWebgl(): boolean {
  try {
    const gl = document.createElement('canvas').getContext('webgl2');
    gl?.getExtension('WEBGL_lose_context')?.loseContext();
    return gl !== null;
  } catch {
    return false;
  }
}

function signals(): Signals {
  const nav = navigator as NetworkNavigator;
  return {
    webgl: hasWebgl(),
    reducedMotion: matchMedia('(prefers-reduced-motion: reduce)').matches,
    saveData: nav.connection?.saveData === true,
    memory: nav.deviceMemory,
    cores: nav.hardwareConcurrency,
    width: window.innerWidth,
    coarsePointer: matchMedia('(pointer: coarse)').matches,
    forced: new URLSearchParams(location.search).get('3d'),
  };
}

async function start(stage: HTMLElement) {
  const tier = chooseTier(signals());
  stage.dataset['tier'] = tier;
  const canvas = stage.querySelector('canvas');
  if (tier === 'off' || !canvas) return;
  try {
    const { createScene } = await import('../scene/scene');
    const textures = JSON.parse(stage.dataset['textures'] ?? '{}') as Record<string, string>;
    const scene = await createScene(canvas, textures, tier, () => {
      stage.classList.remove('is-live');
    });
    stage.classList.add('is-live');

    const buttons = [...document.querySelectorAll<HTMLButtonElement>('[data-focus]')];
    for (const button of buttons) {
      button.addEventListener('click', () => {
        scene.focus(button.dataset['focus'] ?? 'all');
        for (const other of buttons) other.setAttribute('aria-pressed', String(other === button));
      });
    }
    document.querySelector('[data-stage-controls]')?.removeAttribute('hidden');
  } catch (error) {
    console.warn('3D stage unavailable, keeping the still picture.', error);
    stage.classList.remove('is-live');
  }
}

const stage = document.querySelector<HTMLElement>('[data-stage]');
if (stage) {
  const whenIdle = () =>
    'requestIdleCallback' in window
      ? requestIdleCallback(() => void start(stage), { timeout: 2000 })
      : setTimeout(() => void start(stage), 300);
  if (document.readyState === 'complete') whenIdle();
  else window.addEventListener('load', whenIdle, { once: true });
}
