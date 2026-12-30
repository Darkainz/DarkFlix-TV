// An address ending in #section must land at once; later jumps glide.
addEventListener('load', () => setTimeout(() => document.documentElement.classList.add('is-settled'), 100));

/** The visitor's own platform stands out; one without a version is told so. */
const agent = navigator.userAgent;
// Chrome on a large Android tablet calls itself desktop Linux by default: a Linux with a touch screen is one.
const android = /Android/.test(agent) || (/Linux x86_64/.test(agent) && navigator.maxTouchPoints > 1);
const platform = android ? 'android' : /Windows/.test(agent) ? 'windows' : null;
const unsupported = !platform && /iPhone|iPad|iPod|Macintosh|Linux|CrOS/.test(agent);
// Only a device that says it is a television gets the television steps.
const television = android && /\bTV\b|BRAVIA|AFT[A-Z]|Chromecast|SmartTV/i.test(agent);
const androidSteps = television ? '#installer-tv' : '#installer-android';
for (const button of document.querySelectorAll<HTMLElement>('[data-download]')) {
  if (unsupported || (platform && button.dataset['download'] !== platform)) button.classList.add('secondary');
}

const help = document.querySelector<HTMLAnchorElement>('[data-help-link]');
if (help && platform) help.href = platform === 'android' ? androidSteps : '#installer-windows';

if (unsupported) {
  document.querySelector('[data-help]')?.setAttribute('hidden', '');
  document.querySelector('[data-actions]')?.setAttribute('hidden', '');
  document.querySelector('[data-unsupported]')?.removeAttribute('hidden');
  const copy = document.querySelector<HTMLButtonElement>('[data-copy]');
  const said = document.querySelector('[data-copied]');
  copy?.addEventListener('click', async () => {
    try {
      await navigator.clipboard.writeText(location.origin + location.pathname);
      copy.textContent = 'Lien copié';
      if (said) said.textContent = 'Lien copié.';
    } catch {
      if (said) said.textContent = 'Copie impossible : copiez l’adresse de cette page.';
    }
  });
}

// The warning the system is about to show, said before it appears.
const NEXT = {
  android: television
    ? ['Ouvrez le fichier avec un gestionnaire de fichiers, puis autorisez l’installation.', androidSteps]
    : ['Ouvrez le fichier, puis autorisez l’installation depuis cette source.', androidSteps],
  windows: ['Si Windows vous avertit : « Informations complémentaires », puis « Exécuter quand même ».', '#installer-windows'],
};
const after = document.querySelector<HTMLElement>('[data-after]');
for (const button of document.querySelectorAll<HTMLElement>('.hero [data-download]')) {
  button.addEventListener('click', () => {
    if (!after) return;
    const [text, target] = NEXT[button.dataset['download'] as keyof typeof NEXT] as [string, string];
    const link = Object.assign(document.createElement('a'), { href: target, textContent: 'Toutes les étapes' });
    after.replaceChildren(`${text} `, link);
  });
}
