import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';
import { release } from '../unit/fixtures';

const API = 'https://api.github.com/**';
const hero = (page: Page, platform: string) => page.locator(`#accueil [data-download="${platform}"]`);

/** GitHub is answered locally: the tests neither depend on it nor use up its quota. */
async function github(page: Page, body: unknown, status = 200) {
  await page.route(API, (route) => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(body) }));
}

/** Errors the page itself raised; a refused API call is one the tests provoke. */
function watchErrors(page: Page) {
  const errors: string[] = [];
  page.on('pageerror', (error) => errors.push(error.message));
  page.on('console', (message) => {
    if (message.type() === 'error' && !/status of (403|500)|ERR_FAILED|ERR_INTERNET/.test(message.text())) {
      errors.push(message.text());
    }
  });
  return errors;
}

test('links each platform to the file of the latest stable release', async ({ page }) => {
  const errors = watchErrors(page);
  await github(page, [release('9.1.0-beta.1', { prerelease: true }), release('9.0.0')]);
  await page.goto('/');
  await expect(hero(page, 'android')).toHaveAttribute('href', /\/download\/v9\.0\.0\/DarkFlix-TV-9\.0\.0\.apk$/);
  await expect(hero(page, 'windows')).toHaveAttribute('href', /\/download\/v9\.0\.0\/darkflix-9\.0\.0-win-x64-nsis\.exe$/);
  await expect(hero(page, 'android')).toContainText('APK, version 9.0.0, 5,1 Mo');
  await expect(page.locator('#versions')).toContainText('Dernière version stable : 9.0.0');
  await expect(page.locator('#versions .preview')).toContainText('Préversion 9.1.0-beta.1');
  await expect(page.locator('#versions')).toContainText('Add a thing');
  await expect(page.locator('#telecharger')).toContainText('darkflix-9.0.0-win-x64-nsis.exe');
  expect(errors).toEqual([]);
});

test('keeps the files known at build time when the API refuses', async ({ page }) => {
  await github(page, { message: 'API rate limit exceeded' }, 403);
  await page.goto('/');
  await expect(page.locator('[data-release-status]')).toContainText('n’ont pas pu être actualisées');
  await expect(hero(page, 'android')).toHaveAttribute('href', /\/releases\/download\/.+\.apk$/);
  await expect(hero(page, 'windows')).toHaveAttribute('href', /\/releases\/download\/.+\.exe$/);
  await expect(page.getByRole('button', { name: 'Réessayer' })).toBeVisible();
});

test('offers no fake button when a file is missing', async ({ page }) => {
  const partial = release('9.0.0');
  partial.assets = partial.assets.filter((item) => !item.name.endsWith('.exe'));
  await github(page, [partial]);
  await page.goto('/');
  await expect(hero(page, 'windows')).toHaveAttribute('href', /\/releases\/tag\/v9\.0\.0$/);
  await expect(hero(page, 'windows')).toContainText('Voir la version 9.0.0');
  await expect(page.locator('[data-download-note="windows"]')).toContainText('ne contient pas de fichier Windows');
});

test('keeps the built version when GitHub lists none', async ({ page }) => {
  await github(page, []);
  await page.goto('/');
  await expect(page.locator('[data-release-status]')).toContainText('connue à la mise à jour de ce site');
  await expect(hero(page, 'android')).toHaveAttribute('href', /\/releases\/download\/.+\.apk$/);
});

test('is complete without scripts', async ({ browser }) => {
  const context = await browser.newContext({ javaScriptEnabled: false });
  const page = await context.newPage();
  await page.goto('/');
  await expect(hero(page, 'android')).toHaveAttribute('href', /\/releases\/download\/.+\.apk$/);
  await expect(page.locator('[data-shape]')).toHaveCount(4);
  for (const item of await page.locator('[data-shape]').all()) await expect(item).toBeVisible();
  await context.close();
});

test('reshapes one screen into the four devices', async ({ page }) => {
  const errors = watchErrors(page);
  await github(page, []);
  await page.goto('/');
  const device = page.locator('[data-device]');
  const ratio = async () => {
    const box = (await device.boundingBox())!;
    return box.width / box.height;
  };
  await page.getByRole('button', { name: 'Télé', exact: true }).click();
  await expect.poll(ratio).toBeGreaterThan(1.6);
  await page.getByRole('button', { name: 'Téléphone', exact: true }).click();
  await expect.poll(ratio).toBeLessThan(0.6);
  await expect(page.locator('[data-shape="telephone"]')).toHaveClass(/is-current/);
  expect(errors).toEqual([]);
});

test('stacks the devices when motion is reduced', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await github(page, []);
  await page.goto('/');
  await expect(page.locator('[data-shapes]')).not.toHaveClass(/is-morphing/);
  for (const item of await page.locator('[data-shape]').all()) await expect(item).toBeVisible();
  await expect(page.locator('[data-morph]')).toBeHidden();
});

test('every in-page link has a target and every picture loads', async ({ page }) => {
  await github(page, [release('9.0.0')]);
  await page.goto('/');
  const broken = await page.evaluate(() =>
    [...document.querySelectorAll('a[href^="#"]')]
      .map((a) => a.getAttribute('href')!)
      .filter((href) => !document.getElementById(href.slice(1))),
  );
  expect(broken).toEqual([]);
  const assets = await page.evaluate(() => [
    ...[...document.querySelectorAll('img[src]')].map((img) => img.getAttribute('src')!),
    ...[...document.querySelectorAll('link[rel*="icon"]')].map((link) => link.getAttribute('href')!),
  ]);
  for (const url of new Set(assets.filter(Boolean))) {
    expect((await page.request.get(url)).status(), url).toBe(200);
  }
});

for (const [width, height] of [
  [320, 640],
  [390, 844],
  [768, 1024],
  [1024, 768],
  [1440, 900],
  [2560, 1440],
] as const) {
  test(`fits ${width}×${height} without sideways scrolling, download in reach`, async ({ page }) => {
    await page.setViewportSize({ width, height });
    await github(page, [release('9.0.0')]);
    await page.goto('/');
    await expect(page.locator('[data-release-status]')).toHaveAttribute('data-state', 'ready');
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
    expect(overflow).toBeLessThanOrEqual(0);
    await expect(page.getByRole('link', { name: 'Télécharger', exact: true }).first()).toBeInViewport();
  });
}

test('ships the licences of what it bundles', async ({ page }) => {
  await github(page, []);
  await page.goto('/');
  const href = await page.getByRole('link', { name: 'Licences tierces' }).getAttribute('href');
  const text = await (await page.request.get(href!)).text();
  for (const needed of ['Bricolage Grotesque', 'Inter', 'SIL OPEN FONT LICENSE']) expect(text).toContain(needed);
});

for (const [name, width] of [
  ['computer', 1440],
  ['phone', 390],
] as const) {
  test(`passes the automated accessibility checks on a ${name}`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await github(page, [release('9.0.0')]);
    await page.goto('/');
    await expect(page.locator('[data-release-status]')).toHaveAttribute('data-state', 'ready');
    for (const summary of await page.locator('summary').all()) await summary.click();
    const { violations } = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21aa', 'wcag22aa', 'best-practice']).analyze();
    expect(violations.map((v) => `${v.id}: ${v.nodes.map((n) => n.target).join(', ')}`)).toEqual([]);
  });
}

test('tells an iPhone visitor there is no version for it', async ({ browser }) => {
  const context = await browser.newContext({ userAgent: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X)' });
  const page = await context.newPage();
  await github(page, []);
  await page.goto('/');
  await expect(page.locator('[data-unsupported]')).toContainText('n’existe pas pour iPhone');
  await expect(page.locator('[data-help]')).toBeHidden();
  for (const platform of ['android', 'windows']) await expect(hero(page, platform)).toBeHidden();
  await expect(page.getByRole('button', { name: 'Copier le lien pour un autre appareil' })).toBeVisible();
  await context.close();
});

test('warns about the system prompt once a download starts', async ({ page }) => {
  await github(page, []);
  await page.goto('/');
  // The link would leave the page: keep it here, the message is what is tested.
  await page.evaluate(() => document.addEventListener('click', (event) => event.preventDefault()));
  await hero(page, 'windows').click();
  await expect(page.locator('[data-after]')).toContainText('Exécuter quand même');
});

test('runs the two scroll effects in the built site', async ({ page }) => {
  await github(page, []);
  await page.goto('/');
  for (const selector of ['.download-zone', '.pair img']) {
    const names = await page.locator(selector).first().evaluate((element) =>
      element.getAnimations().map((animation) => animation.timeline?.constructor.name),
    );
    expect(names, selector).toContain('ViewTimeline');
  }
  // Scrolled past, the zone is whole and the captures are fully lit.
  await page.locator('#installation').evaluate((element) => element.scrollIntoView({ behavior: 'instant' }));
  await expect(page.locator('.download-zone')).toHaveCSS('clip-path', /^inset\(0(px|%)( 0(px|%))*( round 0px)?\)$/);
});

test('never goes back to an older version than the one it was built with', async ({ page }) => {
  await page.addInitScript(() => {
    const old = {
      tag_name: 'v0.0.1',
      draft: false,
      prerelease: false,
      published_at: '2020-01-01T00:00:00Z',
      html_url: 'https://github.com/Darkainz/DarkFlix-TV/releases/tag/v0.0.1',
      body: '',
      assets: [],
    };
    localStorage.setItem('darkflix.releases.v1', JSON.stringify({ savedAt: Date.now() - 3 * 86400000, payload: [old] }));
  });
  await page.route('https://api.github.com/**', (route) => route.fulfill({ status: 403, body: '{}' }));
  await page.goto('/');
  await expect(page.locator('[data-release-status]')).toContainText('connue à la mise à jour de ce site');
  await expect(hero(page, 'android')).toHaveAttribute('href', /\/releases\/download\/.+\.apk$/);
  await expect(hero(page, 'android')).not.toHaveAttribute('href', /v0\.0\.1/);
  await expect(page.locator('[data-help]')).toContainText('. Gratuit, code ouvert.');
});
