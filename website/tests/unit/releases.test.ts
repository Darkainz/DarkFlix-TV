import { describe, expect, it } from 'vitest';
import {
  changeTitles,
  compareVersions,
  formatDate,
  formatSize,
  parseReleases,
  selectReleases,
} from '../../src/lib/releases';
import { asset, release } from './fixtures';

describe('parseReleases', () => {
  it('picks the APK and the installer, not their checksums or update files', () => {
    const [parsed] = parseReleases([release('2.0.0')]);
    expect(parsed?.assets.android?.name).toBe('DarkFlix-TV-2.0.0.apk');
    expect(parsed?.assets.windows?.name).toBe('darkflix-2.0.0-win-x64-nsis.exe');
    expect(parsed?.assets.windows?.sha256).toBe('a'.repeat(64));
  });

  it('never offers an MSI or an unrelated executable', () => {
    const [parsed] = parseReleases([
      release('2.0.0', { assets: [asset('v2.0.0', 'darkflix-2.0.0-win-x64.msi'), asset('v2.0.0', 'setup.exe')] }),
    ]);
    expect(parsed?.assets).toEqual({});
  });

  it('refuses a download link that leaves the repository', () => {
    const rogue = { ...asset('v2.0.0', 'DarkFlix-TV-2.0.0.apk'), browser_download_url: 'https://example.com/DarkFlix-TV-2.0.0.apk' };
    const [parsed] = parseReleases([release('2.0.0', { assets: [rogue] })]);
    expect(parsed?.assets.android).toBeUndefined();
  });

  it('ignores a file that is not fully uploaded, or empty', () => {
    const [parsed] = parseReleases([
      release('2.0.0', {
        assets: [
          { ...asset('v2.0.0', 'DarkFlix-TV-2.0.0.apk'), state: 'starter' },
          asset('v2.0.0', 'darkflix-2.0.0-win-x64-nsis.exe', 0),
        ],
      }),
    ]);
    expect(parsed?.assets).toEqual({});
  });

  it('drops drafts and entries that are not releases', () => {
    const parsed = parseReleases([
      release('2.0.0', { draft: true }),
      release('1.0.0', { published_at: 'soon' }),
      release('1.1.0', { html_url: 'https://example.com' }),
      { message: 'Not Found' },
      null,
    ]);
    expect(parsed).toEqual([]);
  });

  it('throws when the answer is not a list', () => {
    expect(() => parseReleases({ message: 'API rate limit exceeded' })).toThrow(TypeError);
  });
});

describe('selectReleases', () => {
  const pick = (...items: unknown[]) => selectReleases(parseReleases(items));

  it('takes the highest stable version, even when an older line was published later', () => {
    const { stable } = pick(release('1.9.9', { published_at: '2030-06-01T00:00:00Z' }), release('2.0.0'));
    expect(stable?.version).toBe('2.0.0');
  });

  it('shows a pre-release only when it prepares something newer', () => {
    expect(pick(release('2.0.0'), release('2.1.0-beta.1', { prerelease: true })).preview?.version).toBe('2.1.0-beta.1');
    expect(pick(release('2.1.0'), release('2.1.0-beta.1', { prerelease: true })).preview).toBeNull();
  });

  it('treats a beta tag as a pre-release even when the box was not ticked', () => {
    expect(pick(release('3.0.0-beta.1')).stable).toBeNull();
  });
});

describe('changeTitles', () => {
  it('keeps the change titles without authors, links or the version bump', () => {
    const body = [
      'Install the APK.',
      '- not a change',
      "## What's Changed",
      "* Fix the player by @a in https://github.com/x/y/pull/2",
      '* Version 2.0.0 by @a in https://github.com/x/y/pull/3',
      '* **Choose** a [source](https://example.com)',
      '## Full Changelog',
      '* not this either',
    ].join('\r\n');
    expect(changeTitles(body)).toEqual(['Fix the player', 'Choose a source']);
  });

  it('leaves titles naming an outside service to the notes on GitHub', () => {
    expect(changeTitles("## What's Changed\n* Add Movix players\n* Better search")).toEqual(['Better search']);
  });

  it('also leaves out titles that only name a player or a host', () => {
    const titles = ['Add the Multi and SwiftFlow players', 'Play Vodix natively', 'Drop Vidzy sources', 'Add KissKH'];
    expect(changeTitles(`## What's Changed\n${titles.map((title) => `* ${title}`).join('\n')}`)).toEqual([]);
  });

  it('stops at the limit and copes with no notes', () => {
    const body = `## What's Changed\n${Array.from({ length: 10 }, (_, i) => `* Change ${i}`).join('\n')}`;
    expect(changeTitles(body, 3)).toHaveLength(3);
    expect(changeTitles('')).toEqual([]);
  });
});

describe('formatting', () => {
  it('compares versions numerically', () => {
    expect(compareVersions('0.10.0', '0.9.0')).toBeGreaterThan(0);
  });

  it('writes sizes and dates the French way', () => {
    expect(formatSize(5_147_716)).toBe('5,1 Mo');
    expect(formatSize(75_129_121)).toBe('75 Mo');
    expect(formatDate('2030-05-01T23:30:00Z')).toBe('1 mai 2030');
  });
});
