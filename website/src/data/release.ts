/** The releases known when the site was built: what every button shows before GitHub is asked. */
import snapshot from './releases.json';
import { formatDate, formatSize, LATEST_URL, parseReleases, selectReleases, type Platform } from '../lib/releases';

export const known = snapshot;
export const stable = selectReleases(parseReleases(snapshot)).stable;
export const publishedOn = stable ? formatDate(stable.publishedAt) : '';

const KIND: Record<Platform, string> = { android: 'APK', windows: 'Installateur' };

export function download(platform: Platform) {
  const asset = stable?.assets[platform];
  return asset
    ? { href: asset.url, detail: `${KIND[platform]}, version ${stable!.version}, ${formatSize(asset.size)}`, asset }
    : { href: LATEST_URL, detail: `${KIND[platform]}, dernière version`, asset: null };
}
