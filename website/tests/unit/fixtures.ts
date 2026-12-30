/** Made-up GitHub answers: only the fields the site reads. */
const REPO = 'https://github.com/Darkainz/DarkFlix-TV/releases';

export function asset(tag: string, name: string, size = 1_000_000) {
  return {
    name,
    size,
    state: 'uploaded',
    digest: `sha256:${'a'.repeat(64)}`,
    browser_download_url: `${REPO}/download/${tag}/${name}`,
  };
}

export function release(version: string, extra: Record<string, unknown> = {}) {
  const tag = `v${version}`;
  return {
    tag_name: tag,
    draft: false,
    prerelease: false,
    published_at: '2030-05-01T10:00:00Z',
    html_url: `${REPO}/tag/${tag}`,
    body: "## What's Changed\n* Add a thing by @someone in https://github.com/x/y/pull/1\n",
    assets: [
      asset(tag, `DarkFlix-TV-${version}.apk`, 5_100_000),
      asset(tag, `DarkFlix-TV-${version}.apk.idsig`),
      asset(tag, `DarkFlix-TV-${version}.apk.sha256`),
      asset(tag, `darkflix-${version}-win-x64-nsis.exe`, 75_000_000),
      asset(tag, `darkflix-${version}-win-x64-nsis.exe.blockmap`),
      asset(tag, 'latest.json'),
    ],
    ...extra,
  };
}
