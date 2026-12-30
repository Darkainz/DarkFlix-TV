// Writes the latest releases into the site before it is built, so the buttons carry the real files even
// when a visitor's request to GitHub is refused. A failure keeps the last snapshot and never stops the build.
import { readFileSync, writeFileSync } from 'node:fs';

const FILE = new URL('../src/data/releases.json', import.meta.url);
const API = 'https://api.github.com/repos/Darkainz/DarkFlix-TV/releases?per_page=30';

const pick = (source, keys) => Object.fromEntries(keys.filter((key) => key in source).map((key) => [key, source[key]]));
const slim = (releases) =>
  releases.filter((release) => release && release.draft !== true).map((release) => ({
    ...pick(release, ['tag_name', 'draft', 'prerelease', 'published_at', 'html_url', 'body']),
    assets: (release.assets ?? []).map((asset) => pick(asset, ['name', 'size', 'state', 'digest', 'browser_download_url'])),
  }));

try {
  const token = process.env.GITHUB_TOKEN;
  const response = await fetch(process.env.RELEASES_SOURCE || API, {
    headers: { Accept: 'application/vnd.github+json', ...(token && { Authorization: `Bearer ${token}` }) },
    signal: AbortSignal.timeout(8000),
  });
  if (!response.ok) throw new Error(`GitHub answered ${response.status}`);
  const releases = slim(await response.json());
  const usable = releases.some(
    (release) => !release.prerelease && release.tag_name && release.published_at && release.assets.some((a) => a.state === 'uploaded'),
  );
  if (!usable) throw new Error('GitHub listed no usable stable release');
  writeFileSync(FILE, `${JSON.stringify(releases, null, 1)}\n`);
} catch (error) {
  readFileSync(FILE); // There must be a snapshot to fall back on.
  console.warn(`Releases not refreshed, keeping the last snapshot: ${error.message}`);
}
