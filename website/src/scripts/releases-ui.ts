/**
 * Fills the download buttons and the versions section. The page is complete without it: every
 * button already leads to the latest release on GitHub, and stays that way when GitHub cannot
 * be read or a file is missing.
 */
import {
  changeTitles,
  formatDate,
  formatSize,
  RELEASES_URL,
  selectReleases,
  type Platform,
  type Release,
} from '../lib/releases';
import { loadReleases, type Failure, type ReleasesResult } from '../lib/releases-client';

const PLATFORM_NAMES: Record<Platform, string> = { android: 'Android', windows: 'Windows' };

const FAILURES: Record<Failure, string> = {
  network: 'GitHub ne répond pas. Vérifiez votre connexion.',
  'rate-limit': 'GitHub limite momentanément les demandes depuis votre réseau.',
  server: 'GitHub signale une erreur de son côté.',
  invalid: 'La réponse de GitHub n’a pas pu être lue.',
};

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
        if (detail) detail.textContent = `Version ${stable.version}, ${formatSize(asset.size)}`;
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

function render(result: ReleasesResult) {
  const status = document.querySelector<HTMLElement>('[data-release-status]');
  const list = document.querySelector<HTMLElement>('[data-release-list]');
  if (!status || !list) return;

  if (result.status === 'error') {
    status.textContent = `${FAILURES[result.failure]} Les boutons de téléchargement mènent à la dernière version sur GitHub.`;
    status.dataset['state'] = 'error';
    return;
  }
  const { stable, preview } = selectReleases(result.releases);
  if (!stable) {
    status.textContent = 'Aucune version stable n’est publiée pour le moment. Consultez la page des versions sur GitHub.';
    status.dataset['state'] = 'empty';
  } else {
    fillDownloads(stable);
    if (result.status === 'stale') {
      const saved = formatDate(new Date(result.savedAt).toISOString());
      status.textContent = `${FAILURES[result.failure]} Voici les informations enregistrées le ${saved}.`;
      status.dataset['state'] = 'stale';
    } else {
      status.textContent = `Dernière version stable : ${stable.version}.`;
      status.dataset['state'] = 'ready';
    }
  }
  list.replaceChildren();
  if (stable) list.append(releaseBlock(stable, 'Version'));
  if (preview) {
    const block = releaseBlock(preview, 'Préversion');
    block.classList.add('preview');
    block.prepend(element('p', 'Version de test, moins éprouvée que la version stable.', 'preview-warning'));
    list.append(block);
  }
}

function storage() {
  try {
    return window.localStorage;
  } catch {
    return null; // Storage is blocked: nothing is remembered.
  }
}

void loadReleases({ fetch: window.fetch.bind(window), storage: storage(), now: Date.now }).then(render);
