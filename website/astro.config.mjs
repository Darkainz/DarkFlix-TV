import { defineConfig } from 'astro/config';

// Nothing public is assumed: a host that serves the site under a sub-path (GitHub Pages
// for instance) sets SITE_BASE, and one that knows its own address sets SITE_URL.
// Vercel gives the project's public host name by itself.
const vercel = process.env.VERCEL_PROJECT_PRODUCTION_URL;
export default defineConfig({
  site: process.env.SITE_URL || (vercel ? `https://${vercel}` : undefined),
  base: process.env.SITE_BASE || '/',
  build: { inlineStylesheets: 'never' },
  // The default CSS minifier folds animation-timeline into `animation`, which no browser accepts.
  vite: { build: { cssMinify: false, assetsInlineLimit: 0, chunkSizeWarningLimit: 700 } },
});
