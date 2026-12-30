/** Fetches the releases, remembers the last good answer, and says why when it cannot. */
import { parseReleases, RELEASES_API, type Release } from './releases';

export const CACHE_KEY = 'darkflix.releases.v1';
/** GitHub allows 60 unauthenticated requests an hour from one address. */
export const CACHE_FRESH_MS = 10 * 60 * 1000;
const TIMEOUT_MS = 8000;

export type Failure = 'network' | 'rate-limit' | 'server' | 'invalid';

export type ReleasesResult =
  | { status: 'ok'; releases: Release[] }
  | { status: 'stale'; releases: Release[]; savedAt: number; failure: Failure }
  | { status: 'error'; failure: Failure };

export interface Dependencies {
  fetch: typeof fetch;
  storage: Pick<Storage, 'getItem' | 'setItem'> | null;
  now: () => number;
}

interface Cached {
  savedAt: number;
  payload: unknown;
}

function readCache(storage: Dependencies['storage']): { savedAt: number; releases: Release[] } | null {
  try {
    const cached = JSON.parse(storage?.getItem(CACHE_KEY) ?? 'null') as Cached | null;
    if (!cached || typeof cached.savedAt !== 'number') return null;
    // Parsed again on the way out: storage is as untrusted as the network.
    return { savedAt: cached.savedAt, releases: parseReleases(cached.payload) };
  } catch {
    return null;
  }
}

function writeCache(storage: Dependencies['storage'], cached: Cached): void {
  try {
    storage?.setItem(CACHE_KEY, JSON.stringify(cached));
  } catch {
    // Private browsing or a full quota: the next visit asks GitHub again.
  }
}

class Refused extends Error {
  constructor(readonly failure: Failure) {
    super(failure);
  }
}

async function request(deps: Dependencies): Promise<unknown> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), TIMEOUT_MS);
  try {
    let response: Response;
    try {
      response = await deps.fetch(RELEASES_API, {
        headers: { Accept: 'application/vnd.github+json' },
        signal: controller.signal,
      });
    } catch {
      throw new Refused('network');
    }
    if (response.status === 403 || response.status === 429) throw new Refused('rate-limit');
    if (!response.ok) throw new Refused('server');
    try {
      return await response.json();
    } catch {
      throw new Refused(controller.signal.aborted ? 'network' : 'invalid');
    }
  } finally {
    clearTimeout(timer);
  }
}

export async function loadReleases(deps: Dependencies): Promise<ReleasesResult> {
  const cached = readCache(deps.storage);
  const age = cached ? deps.now() - cached.savedAt : Infinity;
  if (cached && age >= 0 && age < CACHE_FRESH_MS) return { status: 'ok', releases: cached.releases };

  let failure: Failure;
  try {
    const payload = await request(deps);
    const releases = parseReleases(payload);
    writeCache(deps.storage, { savedAt: deps.now(), payload: slim(payload) });
    return { status: 'ok', releases };
  } catch (error) {
    failure = error instanceof Refused ? error.failure : 'invalid';
  }
  return cached
    ? { status: 'stale', releases: cached.releases, savedAt: cached.savedAt, failure }
    : { status: 'error', failure };
}

/** Keeps only what [parseReleases] reads: the full answer carries each author's profile. */
function slim(payload: unknown): unknown {
  if (!Array.isArray(payload)) return payload;
  const pick = (source: Record<string, unknown>, keys: string[]) =>
    Object.fromEntries(keys.filter((key) => key in source).map((key) => [key, source[key]]));
  return payload.map((release: Record<string, unknown>) => ({
    ...pick(release ?? {}, ['tag_name', 'draft', 'prerelease', 'published_at', 'html_url', 'body']),
    assets: Array.isArray(release?.['assets'])
      ? release['assets'].map((asset: Record<string, unknown>) =>
          pick(asset ?? {}, ['name', 'size', 'state', 'digest', 'browser_download_url']),
        )
      : [],
  }));
}
