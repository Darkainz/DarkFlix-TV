import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';
import { release } from '../unit/fixtures';

const API = 'https://api.github.com/**';
const LATEST = 'https://github.com/Darkainz/DarkFlix-TV/releases/latest';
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
  await page.goto('/?3d=off');
  await expect(hero(page, 'android')).toHaveAttribute('href', /\/download\/v9\.0\.0\/DarkFlix-TV-9\.0\.0\.apk$/);
  await expect(hero(page, 'windows')).toHaveAttribute('href', /\/download\/v9\.0\.0\/darkflix-9\.0\.0-win-x64-nsis\.exe$/);
  await expect(hero(page, 'android')).toContainText('Version 9.0.0, 5,1 Mo');
  await expect(page.locator('#versions')).toContainText('Dernière version stable : 9.0.0');
  await expect(page.locator('#versions .preview')).toContainText('Préversion 9.1.0-beta.1');
  await expect(page.locator('#versions')).toContainText('Add a thing');
  await expect(page.locator('#telecharger')).toContainText('darkflix-9.0.0-win-x64-nsis.exe');
  expect(errors).toEqual([]);
});

test('keeps links to GitHub and explains when the API refuses', async ({ page }) => {
  await github(page, { message: 'API rate limit exceeded' }, 403);
  await page.goto('/?3d=off');
  await expect(page.locator('[data-release-status]')).toContainText('GitHub limite momentanément');
  await expect(hero(page, 'android')).toHaveAttribute('href', LATEST);
  await expect(hero(page, 'windows')).toHaveAttribute('href', LATEST);
});

test('offers no fake button when a file is missing', async ({ page }) => {
  const partial = release('9.0.0');
  partial.assets = partial.assets.filter((item) => !item.name.endsWith('.exe'));
  await github(page, [partial]);
  await page.goto('/?3d=off');
  await expect(hero(page, 'windows')).toHaveAttribute('href', /\/releases\/tag\/v9\.0\.0$/);
  await expect(hero(page, 'windows')).toContainText('Voir la version 9.0.0');
  await expect(page.locator('[data-download-note="windows"]')).toContainText('ne contient pas de fichier Windows');
});

test('says so when nothing is published', async ({ page }) => {
  await github(page, []);
  await page.goto('/?3d=off');
  await expect(page.locator('[data-release-status]')).toContainText('Aucune version stable');
  await expect(hero(page, 'android')).toHaveAttribute('href', LATEST);
});

test('is complete without scripts', async ({ browser }) => {
  const context = await browser.newContext({ javaScriptEnabled: false });
  const page = await context.newPage();
  await page.goto('/');
  await expect(hero(page, 'android')).toHaveAttribute('href', LATEST);
  await expect(page.locator('#appareils [data-panel]')).toHaveCount(4);
  for (const panel of await page.locator('#appareils [data-panel]').all()) await expect(panel).toBeVisible();
  await expect(page.locator('.stage-still img').first()).toBeVisible();
  await context.close();
});

test('draws the 3D stage and lets the keyboard choose a device', async ({ page }) => {
  const errors = watchErrors(page);
  await github(page, [release('9.0.0')]);
  // The lite tier draws only on demand: once settled, only a camera move changes the picture.
  await page.goto('/?3d=lite');
  await expect(page.locator('[data-stage]')).toHaveClass(/is-live/, { timeout: 30_000 });
  const pc = page.getByRole('button', { name: 'PC', exact: true });
  const canvas = page.locator('[data-stage] canvas');
  // Focusing scrolls and draws a ring that reaches over the canvas: do it before the reference picture.
  await pc.focus();
  await page.mouse.move(0, 0);
  let before = await canvas.screenshot();
  await expect
    .poll(async () => {
      const now = await canvas.screenshot();
      const settled = now.equals(before);
      before = now;
      return settled;
    }, { intervals: [500] })
    .toBe(true);
  await page.keyboard.press('Enter');
  await expect(pc).toHaveAttribute('aria-pressed', 'true');
  // The camera really moved, not only the button's state.
  await expect.poll(async () => (await canvas.screenshot()).equals(before)).toBe(false);
  expect(errors).toEqual([]);
});

test('takes the device buttons away when the graphics context is lost', async ({ page }) => {
  await github(page, []);
  await page.goto('/?3d=full');
  const stage = page.locator('[data-stage]');
  await expect(stage).toHaveClass(/is-live/, { timeout: 30_000 });
  await page.evaluate(() => {
    const canvas = document.querySelector<HTMLCanvasElement>('[data-stage] canvas')!;
    canvas.getContext('webgl2')!.getExtension('WEBGL_lose_context')!.loseContext();
  });
  await expect(stage).not.toHaveClass(/is-live/);
  await expect(page.locator('[data-stage-controls]')).toBeHidden();
});

test('does not move the download buttons when the 3D arrives', async ({ page }) => {
  // The jump only shows where the stage column is the taller one.
  await page.setViewportSize({ width: 1440, height: 900 });
  await github(page, [release('9.0.0')]);
  await page.goto('/?3d=off');
  const top = async () => (await hero(page, 'android').boundingBox())!.y;
  await expect(hero(page, 'android')).toContainText('Version 9.0.0');
  await page.evaluate(() => document.fonts.ready);
  const without = await top();
  await page.goto('/?3d=lite');
  await expect(page.locator('[data-stage]')).toHaveClass(/is-live/, { timeout: 30_000 });
  await expect(hero(page, 'android')).toContainText('Version 9.0.0');
  await page.evaluate(() => document.fonts.ready);
  expect(Math.abs((await top()) - without)).toBeLessThan(2);
});

test('keeps the still picture when WebGL is missing', async ({ page }) => {
  await page.addInitScript(() => {
    HTMLCanvasElement.prototype.getContext = () => null;
  });
  await github(page, [release('9.0.0')]);
  await page.goto('/');
  await expect(page.locator('[data-stage]')).toHaveAttribute('data-tier', 'off', { timeout: 10_000 });
  await expect(page.locator('.stage-still img').first()).toBeVisible();
  await expect(page.locator('[data-stage-controls]')).toBeHidden();
});

test('respects reduced motion', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await github(page, []);
  await page.goto('/?3d=still');
  await expect(page.locator('[data-stage]')).toHaveClass(/is-live/, { timeout: 30_000 });
  await page.goto('/');
  // Without a forced tier, a browser drawing WebGL in software keeps the still picture instead.
  await expect(page.locator('[data-stage]')).toHaveAttribute('data-tier', /^(still|off)$/, { timeout: 10_000 });
});

test('switches devices with the arrow keys', async ({ page }) => {
  await github(page, []);
  await page.goto('/?3d=off');
  const tabs = page.getByRole('tab');
  await expect(tabs).toHaveCount(4);
  await tabs.first().click();
  await page.keyboard.press('ArrowRight');
  await expect(page.getByRole('tab', { name: 'Téléphone' })).toBeFocused();
  await expect(page.getByRole('tabpanel')).toContainText('Téléphones Android');
  await page.keyboard.press('End');
  await expect(page.getByRole('tabpanel')).toContainText('Windows 10 et 11');
});

test('browses the gallery by keyboard and gives focus back', async ({ page }) => {
  await github(page, []);
  await page.goto('/?3d=off');
  const first = page.locator('[data-gallery] a').first();
  await first.focus();
  await page.keyboard.press('Enter');
  const dialog = page.getByRole('dialog');
  await expect(dialog).toBeVisible();
  const count = dialog.locator('[data-lightbox-count]');
  await expect(count).toContainText('1 sur');
  await page.keyboard.press('ArrowRight');
  await expect(count).toContainText('2 sur');
  const zoom = dialog.getByRole('button', { name: 'Taille réelle' });
  await zoom.focus();
  await page.keyboard.press('Enter');
  await expect(zoom).toHaveAttribute('aria-pressed', 'true');
  // Zoomed, the picture has the focus so that the arrows move around it.
  const view = dialog.getByRole('region', { name: 'Capture affichée' });
  await expect(view).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  // Focus lands on the thumbnail of the picture the visitor was looking at.
  await expect(page.locator('[data-gallery] a').nth(1)).toBeFocused();
});

test('every in-page link has a target and every picture loads', async ({ page }) => {
  await github(page, [release('9.0.0')]);
  await page.goto('/?3d=off');
  const broken = await page.evaluate(() =>
    [...document.querySelectorAll('a[href^="#"]')]
      .map((a) => a.getAttribute('href')!)
      .filter((href) => !document.getElementById(href.slice(1))),
  );
  expect(broken).toEqual([]);
  const assets = await page.evaluate(() => [
    ...[...document.querySelectorAll('img[src]')].map((img) => img.getAttribute('src')!),
    ...[...document.querySelectorAll('[data-gallery] a')].map((a) => a.getAttribute('href')!),
    ...[...document.querySelectorAll('link[rel*="icon"]')].map((link) => link.getAttribute('href')!),
    ...Object.values(JSON.parse(document.querySelector<HTMLElement>('[data-stage]')!.dataset['textures']!) as Record<string, string>),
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

test('opens and closes the menu on a phone', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await github(page, []);
  await page.goto('/?3d=off');
  const button = page.getByRole('button', { name: 'Menu' });
  await button.click();
  await expect(button).toHaveAttribute('aria-expanded', 'true');
  await expect(page.getByRole('link', { name: 'Galerie' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(button).toHaveAttribute('aria-expanded', 'false');
  await expect(button).toBeFocused();
});

test('changes picture with a finger swipe', async ({ browser }) => {
  const context = await browser.newContext({ hasTouch: true, isMobile: true, viewport: { width: 390, height: 800 } });
  const page = await context.newPage();
  await github(page, []);
  await page.goto('/?3d=off');
  await page.locator('[data-gallery] a').first().click();
  await expect(page.locator('[data-lightbox-count]')).toContainText('1 sur');
  const session = await context.newCDPSession(page);
  const touch = (type: 'touchStart' | 'touchMove' | 'touchEnd', x?: number) =>
    session.send('Input.dispatchTouchEvent', { type, touchPoints: x === undefined ? [] : [{ x, y: 400 }] });
  await touch('touchStart', 320);
  for (let x = 290; x >= 80; x -= 30) await touch('touchMove', x);
  await touch('touchEnd');
  await expect(page.locator('[data-lightbox-count]')).toContainText('2 sur');
  // Once pinched in, the same drag looks around the picture instead.
  await session.send('Emulation.setPageScaleFactor', { pageScaleFactor: 3 });
  await expect(page.locator('[data-lightbox-view]')).toHaveClass(/is-pinched/);
  await touch('touchStart', 100);
  for (let x = 90; x >= 10; x -= 10) await touch('touchMove', x);
  await touch('touchEnd');
  await expect(page.locator('[data-lightbox-count]')).toContainText('2 sur');
  await context.close();
});

for (const [width, height] of [
  [640, 280],
  [320, 300],
] as const) {
  test(`lets a ${width}×${height} screen reach the whole menu`, async ({ page }) => {
    await page.setViewportSize({ width, height });
    await github(page, []);
    await page.goto('/?3d=off');
    await page.getByRole('button', { name: 'Menu' }).click();
    const last = page.locator('#site-menu a').last();
    await last.focus();
    await expect(last).toBeInViewport({ ratio: 1 });
  });
}

test('keeps the header on one line', async ({ page }) => {
  await github(page, []);
  for (let width = 360; width <= 1600; width += 20) {
    await page.setViewportSize({ width, height: 800 });
    if (width === 360) await page.goto('/?3d=off');
    const height = await page.locator('.site-header').evaluate((header) => (header as HTMLElement).offsetHeight);
    expect(height, `${width}px`).toBeLessThan(80);
  }
});

test('ships the licences of what it bundles', async ({ page }) => {
  await github(page, []);
  await page.goto('/?3d=off');
  const href = await page.getByRole('link', { name: 'Licences tierces' }).getAttribute('href');
  const text = await (await page.request.get(href!)).text();
  for (const needed of ['three.js authors', 'Inter', 'Cormorant', 'SIL OPEN FONT LICENSE']) expect(text).toContain(needed);
});

for (const [name, width] of [
  ['computer', 1440],
  ['phone', 390],
] as const) {
  test(`passes the automated accessibility checks on a ${name}`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await github(page, [release('9.0.0')]);
    await page.goto('/?3d=off');
    await expect(page.locator('[data-release-status]')).toHaveAttribute('data-state', 'ready');
    for (const summary of await page.locator('summary').all()) await summary.click();
    const { violations } = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21aa', 'wcag22aa', 'best-practice']).analyze();
    expect(violations.map((v) => `${v.id}: ${v.nodes.map((n) => n.target).join(', ')}`)).toEqual([]);
  });
}
