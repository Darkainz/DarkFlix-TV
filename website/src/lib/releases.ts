/** Reads GitHub's release list. Pure functions only: nothing here touches the network or the page. */

export const REPOSITORY_URL = 'https://github.com/Darkainz/DarkFlix-TV';
export const RELEASES_URL = `${REPOSITORY_URL}/releases`;
export const LATEST_URL = `${RELEASES_URL}/latest`;
export const ISSUES_URL = `${REPOSITORY_URL}/issues`;
export const RELEASES_API = 'https://api.github.com/repos/Darkainz/DarkFlix-TV/releases?per_page=30';

export type Platform = 'android' | 'windows';

export interface Asset {
  name: string;
  size: number;
  url: string;
  /** Hex SHA-256 as GitHub computed it, when the API gives one. */
  sha256: string | null;
}

export interface Release {
  version: string;
  prerelease: boolean;
  publishedAt: string;
  url: string;
  notes: string;
  assets: Partial<Record<Platform, Asset>>;
}

/** The installer and the APK that the release workflow attaches; checksums and update files do not match. */
const ASSET_NAMES: Record<Platform, RegExp> = {
  android: /^DarkFlix-TV-[0-9A-Za-z.+-]+\.apk$/i,
  windows: /^darkflix-[0-9A-Za-z.+-]+-win-x64-nsis\.exe$/i,
};

const isRecord = (value: unknown): value is Record<string, unknown> =>
  typeof value === 'object' && value !== null && !Array.isArray(value);

/** A link is followed only when it stays inside this repository's releases on github.com. */
const isReleaseLink = (value: unknown, path: 'tag' | 'download'): value is string =>
  typeof value === 'string' && value.startsWith(`${RELEASES_URL}/${path}/`);

function parseAssets(raw: unknown): Release['assets'] {
  const assets: Release['assets'] = {};
  if (!Array.isArray(raw)) return assets;
  for (const item of raw) {
    if (!isRecord(item)) continue;
    const { name, size, browser_download_url: url, digest, state } = item;
    if (typeof name !== 'string' || typeof size !== 'number' || size <= 0) continue;
    // "uploaded" is the only state in which the file can be fetched.
    if (state !== undefined && state !== 'uploaded') continue;
    if (!isReleaseLink(url, 'download')) continue;
    const sha256 = typeof digest === 'string' ? (/^sha256:([0-9a-f]{64})$/i.exec(digest)?.[1] ?? null) : null;
    for (const platform of Object.keys(ASSET_NAMES) as Platform[]) {
      if (ASSET_NAMES[platform].test(name)) assets[platform] ??= { name, size, url, sha256 };
    }
  }
  return assets;
}

/**
 * Turns an API answer into releases, newest first. Drafts and entries that do not look like a
 * release are dropped; an answer that is not a list at all throws.
 */
export function parseReleases(payload: unknown): Release[] {
  if (!Array.isArray(payload)) throw new TypeError('GitHub did not answer with a list of releases');
  const releases: Release[] = [];
  for (const item of payload) {
    if (!isRecord(item) || item['draft'] === true) continue;
    const { tag_name: tag, published_at: publishedAt, html_url: url, body } = item;
    if (typeof tag !== 'string' || !/^v?\d+\.\d+\.\d+/.test(tag)) continue;
    if (typeof publishedAt !== 'string' || Number.isNaN(Date.parse(publishedAt))) continue;
    if (!isReleaseLink(url, 'tag')) continue;
    releases.push({
      version: tag.replace(/^v/, ''),
      // The tag says so too, in case the box was not ticked on GitHub.
      prerelease: item['prerelease'] === true || tag.includes('-'),
      publishedAt,
      url,
      notes: typeof body === 'string' ? body : '',
      assets: parseAssets(item['assets']),
    });
  }
  return releases.sort((a, b) => Date.parse(b.publishedAt) - Date.parse(a.publishedAt));
}

/** Compares "1.2.3" style numbers; what follows a "-" is ignored. */
export function compareVersions(a: string, b: string): number {
  const parts = (v: string) => v.split('-')[0]!.split('.').map(Number);
  const [x, y] = [parts(a), parts(b)];
  for (let i = 0; i < 3; i++) {
    const difference = (x[i] ?? 0) - (y[i] ?? 0);
    if (difference !== 0) return difference;
  }
  return 0;
}

/** The newest stable version, and a pre-release only when it prepares something newer than it. */
export function selectReleases(releases: Release[]): { stable: Release | null; preview: Release | null } {
  const newestFirst = (list: Release[]) =>
    [...list].sort((a, b) => compareVersions(b.version, a.version) || Date.parse(b.publishedAt) - Date.parse(a.publishedAt));
  const stable = newestFirst(releases.filter((r) => !r.prerelease))[0] ?? null;
  const candidate = newestFirst(releases.filter((r) => r.prerelease))[0] ?? null;
  const preview = candidate && (!stable || compareVersions(candidate.version, stable.version) > 0) ? candidate : null;
  return { stable, preview };
}

// Change titles naming an outside service or player are left to the notes on GitHub: the site
// presents source choice in general terms. Add the name here when the app gains a source.
const OUTSIDE_SERVICES = new RegExp(
  [
    'movix|anime-?sama|stream-?bert|binge-?(bang|api)|hianime|jellyfin|kitsu|cinemeta|internet ?archive|archive\\.org',
    'vidsrc|vidfast|vidlove|aether|vidrift|vidnest|devideosrc|frembed|kinohub|seekstreaming|kisskh|vodix|swift-?flow',
    'vidzy|vidmoly|uqload|sibnet|sendvid|filemoon|darkibox|embedseek|embedorigin|byse|\\bvoe\\b',
  ].join('|'),
  'i',
);

/** The change titles of GitHub's generated notes, without authors and links. */
export function changeTitles(notes: string, limit = 6): string[] {
  const titles: string[] = [];
  let inChanges = false;
  for (const line of notes.split(/\r?\n/)) {
    if (/^#{1,6}\s/.test(line)) {
      inChanges = /what['’]s changed|nouveaut|changements/i.test(line);
      continue;
    }
    const bullet = inChanges ? /^\s*[*-]\s+(.*)$/.exec(line)?.[1] : undefined;
    if (!bullet) continue;
    const title = bullet
      .replace(/\s+by\s+@[\w-]+(\s+in\s+\S+)?\s*$/i, '')
      .replace(/\[([^\]]*)\]\([^)]*\)/g, '$1')
      .replace(/[`*_]/g, '')
      .trim();
    // "Version 1.2.3" is the release itself, not a change.
    if (title && !/^version\s+\d/i.test(title) && !OUTSIDE_SERVICES.test(title)) titles.push(title);
    if (titles.length === limit) break;
  }
  return titles;
}

export function formatSize(bytes: number): string {
  const megabytes = bytes / 1_000_000;
  const digits = megabytes < 10 ? 1 : 0;
  return `${megabytes.toLocaleString('fr-FR', { minimumFractionDigits: digits, maximumFractionDigits: digits })} Mo`;
}

export function formatDate(iso: string): string {
  return new Date(iso).toLocaleDateString('fr-FR', { day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC' });
}
