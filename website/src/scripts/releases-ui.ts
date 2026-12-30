/**
 * Fills the download buttons and the versions section. The page is complete without it: every
 * button already leads to the latest release on GitHub, and stays that way when GitHub cannot
 * be read or a file is missing.
 */
import {
  changeTitles,
  compareVersions,
  formatDate,
  formatSize,
  parseReleases,
  RELEASES_URL,
  selectReleases,
  type Platform,
  type Release,
} from '../lib/releases';
import { loadReleases, type ReleasesResult } from '../lib/releases-client';

const PLATFORM_NAMES: Record<Platform, string> = { android: 'Android', windows: 'Windows' };
const KIND: Record<Platform, string> = { android: 'APK', windows: 'Installateur' };

const all = <T extends Element>(selector: string) => [...document.querySelectorAll<T>(selector)];

const element = <K extends keyof HTMLElementTagNameMap>(tag: K, text = '', className = '') => {
  const node = document.createElement(tag);
  node.textContent = text;
  if (className) node.className = className;
  return node;
};

function link(text: string, href: string) {
  const anchor = element('a', text);
  anchor.href = href;
  anchor.rel = 'noopener';
  return anchor;
}

function fillDownloads(stable: Release) {
  for (const platform of Object.keys(PLATFORM_NAMES) as Platform[]) {
    const asset = stable.assets[platform];
    for (const button of all<HTMLAnchorElement>(`[data-download="${platform}"]`)) {
      const detail = button.querySelector('[data-download-detail]');
      if (asset) {
        button.href = asset.url;
        button.dataset['state'] = 'ready';
        if (detail) detail.textContent = `${KIND[platform]}, version ${stable.version}, ${formatSize(asset.size)}`;
      } else {
        button.href = stable.url;
        button.dataset['state'] = 'missing';
        const label = button.querySelector('[data-download-label]');
        if (label) label.textContent = `Voir la version ${stable.version}`;
        if (detail) detail.textContent = `Fichier ${PLATFORM_NAMES[platform]} absent`;
      }
    }
    for (const note of all<HTMLElement>(`[data-download-note="${platform}"]`)) {
      note.replaceChildren();
      if (asset) {
        note.append(element('span', asset.name, 'file-name'));
        if (asset.sha256) {
          const details = element('details');
          details.append(element('summary', 'Empreinte SHA-256'), element('code', asset.sha256));
          note.append(details);
        }
      } else {
        note.append(
          element('span', `La version ${stable.version} ne contient pas de fichier ${PLATFORM_NAMES[platform]}. `),
          link('Voir toutes les versions sur GitHub', RELEASES_URL),
        );
      }
    }
  }
}

function releaseBlock(release: Release, heading: string) {
  const block = element('article', '', 'release');
  const title = element('h3', `${heading} ${release.version}`);
  const date = element('p', '', 'release-date');
  const time = element('time', formatDate(release.publishedAt));
  time.dateTime = release.publishedAt;
  const platforms = (Object.keys(release.assets) as Platform[]).sort().map((p) => PLATFORM_NAMES[p]);
  date.append('Publiée le ', time, platforms.length ? `, pour ${platforms.join(' et ')}.` : '. Aucun fichier à télécharger.');
  block.append(title, date);

  const changes = changeTitles(release.notes);
  if (changes.length) {
    const list = element('ul');
    list.append(...changes.map((change) => element('li', change)));
    block.append(element('p', 'Changements, tels qu’ils sont titrés sur GitHub :', 'release-intro'), list);
  }
  block.append(link(`Notes complètes de la version ${release.version}`, release.url));
  return block;
}

/** What the site was built with, for the day GitHub does not answer. */
function built(): Release[] {
  try {
    return parseReleases(JSON.parse(document.querySelector('[data-known-releases]')?.textContent ?? '[]'));
  } catch {
    return [];
  }
}

function show(releases: Release[]) {
  const { stable, preview } = selectReleases(releases);
  const list = document.querySelector<HTMLElement>('[data-release-list]');
  if (!list) return null;
  list.replaceChildren();
  if (stable) {
    fillDownloads(stable);
    list.append(releaseBlock(stable, 'Version'));
  }
  if (preview) {
    const block = releaseBlock(preview, 'Préversion');
    block.classList.add('preview');
    block.prepend(element('p', 'Version de test, moins éprouvée que la version stable.', 'preview-warning'));
    list.append(block);
  }
  return stable;
}

function render(result: ReleasesResult) {
  const status = document.querySelector<HTMLElement>('[data-release-status]');
  const retry = document.querySelector<HTMLButtonElement>('[data-release-retry]');
  if (!status) return;
  if (retry) retry.hidden = result.status === 'ok';

  // What GitHub or the visitor's cache says never takes the page back to less than it was built with.
  const known = selectReleases(built()).stable;
  const fresh = result.status === 'error' ? null : selectReleases(result.releases).stable;
  const outdated = known && (!fresh || (result.status === 'stale' && compareVersions(known.version, fresh.version) > 0));
  const stable = show(result.status === 'error' || outdated ? built() : result.releases);

  if (result.status === 'error' || outdated) {
    status.textContent = stable
      ? `Les nouveautés n’ont pas pu être actualisées. Voici la version ${stable.version}, connue à la mise à jour de ce site.`
      : 'Les nouveautés n’ont pas pu être chargées. Elles se lisent aussi sur GitHub.';
    status.dataset['state'] = 'error';
    if (retry) retry.hidden = false;
  } else if (!stable) {
    status.textContent = 'Aucune version stable n’est publiée pour le moment. Consultez la page des versions sur GitHub.';
    status.dataset['state'] = 'empty';
  } else if (result.status === 'stale') {
    const saved = formatDate(new Date(result.savedAt).toISOString());
    status.textContent = `Les nouveautés n’ont pas pu être actualisées. Voici les informations du ${saved}.`;
    status.dataset['state'] = 'stale';
  } else {
    status.textContent = `Dernière version stable : ${stable.version}.`;
    status.dataset['state'] = 'ready';
  }
  const published = document.querySelector('[data-published]');
  if (published && stable) published.textContent = `Version ${stable.version}, publiée le ${formatDate(stable.publishedAt)}.`;
}

function storage() {
  try {
    return window.localStorage;
  } catch {
    return null; // Storage is blocked: nothing is remembered.
  }
}

// The version list arrives after the page and pushes what follows it down. A visitor who came
// for a section and has not moved since is put back on it.
let moved = false;
for (const type of ['wheel', 'touchstart', 'pointerdown', 'keydown']) addEventListener(type, () => (moved = true), { passive: true, once: true });

function load(afterwards?: () => void) {
  void loadReleases({ fetch: window.fetch.bind(window), storage: storage(), now: Date.now }).then((result) => {
    render(result);
    afterwards?.();
  });
}

const retryButton = document.querySelector<HTMLButtonElement>('[data-release-retry]');
retryButton?.addEventListener('click', () => {
  const status = document.querySelector<HTMLElement>('[data-release-status]');
  retryButton.disabled = true;
  if (status) status.textContent = 'Nouvel essai…';
  load(() => {
    retryButton.disabled = false;
    // The button that had the focus is gone once it worked: hand it to the answer.
    if (retryButton.hidden && status) {
      status.tabIndex = -1;
      status.focus();
    }
  });
});
load(() => {
  if (!moved && location.hash) document.getElementById(location.hash.slice(1))?.scrollIntoView({ behavior: 'instant' });
});
