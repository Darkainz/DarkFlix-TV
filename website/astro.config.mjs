import { defineConfig } from 'astro/config';

// Nothing public is assumed: a host that serves the site under a sub-path (GitHub Pages
// for instance) sets SITE_BASE, and one that knows its own address sets SITE_URL.
export default defineConfig({
  site: process.env.SITE_URL || undefined,
  base: process.env.SITE_BASE || '/',
  build: { inlineStylesheets: 'never' },
  vite: { build: { assetsInlineLimit: 0, chunkSizeWarningLimit: 700 } },
});
