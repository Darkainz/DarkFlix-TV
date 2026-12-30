import { describe, expect, it } from 'vitest';
import { chooseTier, type Signals } from '../../src/lib/capability';

const desktop: Signals = {
  webgl: true,
  reducedMotion: false,
  saveData: false,
  memory: 8,
  cores: 8,
  width: 1440,
  coarsePointer: false,
  forced: null,
};

describe('chooseTier', () => {
  it.each<[string, Partial<Signals>, string]>([
    ['a capable computer', {}, 'full'],
    ['no WebGL, whatever is asked', { webgl: false, forced: 'full' }, 'off'],
    ['data saving', { saveData: true }, 'off'],
    ['reduced motion', { reducedMotion: true }, 'still'],
    ['little memory', { memory: 4 }, 'lite'],
    ['few cores', { cores: 2 }, 'lite'],
    ['a narrow window', { width: 390 }, 'lite'],
    ['a touch screen', { coarsePointer: true }, 'lite'],
    ['a browser that says nothing about itself', { memory: undefined, cores: undefined }, 'full'],
    ['a tier asked for in the address', { forced: 'lite' }, 'lite'],
    ['an unknown tier in the address', { forced: 'ultra' }, 'full'],
  ])('%s', (_, signals, tier) => {
    expect(chooseTier({ ...desktop, ...signals })).toBe(tier);
  });
});
