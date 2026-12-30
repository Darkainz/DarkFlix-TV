import { describe, expect, it, vi } from 'vitest';
import { CACHE_FRESH_MS, CACHE_KEY, loadReleases, type Dependencies } from '../../src/lib/releases-client';
import { release } from './fixtures';

function memory() {
  const values = new Map<string, string>();
  return {
    values,
    getItem: (key: string) => values.get(key) ?? null,
    setItem: (key: string, value: string) => void values.set(key, value),
  };
}

const answering = (body: string, status = 200) => vi.fn(async () => new Response(body, { status }));

function deps(fetch: Dependencies['fetch'], storage = memory(), time = 1_000_000): Dependencies {
  return { fetch, storage, now: () => time };
}

describe('loadReleases', () => {
  it('reads the releases and remembers only what the site needs', async () => {
    const storage = memory();
    const body = JSON.stringify([release('2.0.0', { author: { login: 'someone' } })]);
    const result = await loadReleases(deps(answering(body), storage));
    expect(result.status).toBe('ok');
    expect(storage.values.get(CACHE_KEY)).not.toContain('"author"');
  });

  it('does not ask again while the answer is fresh', async () => {
    const storage = memory();
    const fetch = answering(JSON.stringify([release('2.0.0')]));
    await loadReleases(deps(fetch, storage, 1000));
    const again = await loadReleases(deps(fetch, storage, 1000 + CACHE_FRESH_MS - 1));
    expect(again.status).toBe('ok');
    expect(fetch).toHaveBeenCalledTimes(1);
  });

  it.each([
    ['rate-limit', answering('{}', 403)],
    ['rate-limit', answering('{}', 429)],
    ['server', answering('{}', 500)],
    ['invalid', answering('<html>')],
    ['invalid', answering('{"message":"nope"}')],
    ['network', vi.fn(async () => Promise.reject(new TypeError('offline')))],
  ] as const)('says %s when GitHub cannot be read', async (failure, fetch) => {
    expect(await loadReleases(deps(fetch))).toEqual({ status: 'error', failure });
  });

  it('falls back to the last good answer, marked as old', async () => {
    const storage = memory();
    await loadReleases(deps(answering(JSON.stringify([release('2.0.0')])), storage, 1000));
    const later = await loadReleases(deps(answering('{}', 500), storage, 1000 + CACHE_FRESH_MS));
    expect(later).toMatchObject({ status: 'stale', failure: 'server', savedAt: 1000 });
  });

  it('survives a damaged cache and blocked storage', async () => {
    const storage = memory();
    storage.setItem(CACHE_KEY, '{not json');
    const fetch = answering(JSON.stringify([release('2.0.0')]));
    expect((await loadReleases(deps(fetch, storage))).status).toBe('ok');
    expect((await loadReleases({ fetch: answering('[]'), storage: null, now: () => 0 })).status).toBe('ok');
  });
});
