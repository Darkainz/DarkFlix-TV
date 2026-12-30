/** Decides how much of the 3D stage a visitor gets. */

export type Tier = 'off' | 'still' | 'lite' | 'full';

export interface Signals {
  webgl: boolean;
  reducedMotion: boolean;
  saveData: boolean;
  /** Gigabytes, as far as the browser says. */
  memory: number | undefined;
  cores: number | undefined;
  width: number;
  coarsePointer: boolean;
  /** `?3d=off|still|lite|full`, to try a tier by hand. */
  forced: string | null;
}

export function chooseTier(signals: Signals): Tier {
  if (!signals.webgl) return 'off';
  const { forced } = signals;
  if (forced === 'off' || forced === 'still' || forced === 'lite' || forced === 'full') return forced;
  if (signals.saveData) return 'off';
  // Asked for no motion: the devices are drawn, and nothing moves by itself.
  if (signals.reducedMotion) return 'still';
  const weak = (signals.memory ?? 8) <= 4 || (signals.cores ?? 8) <= 4;
  return weak || signals.width < 900 || signals.coarsePointer ? 'lite' : 'full';
}
