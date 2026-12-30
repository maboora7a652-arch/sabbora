import type { Plugin } from 'vite';
import { defineConfig } from 'vitest/config';
import react from '@vitejs/plugin-react';

/** Puts everything into one page, so that both Sabbora apps can show it from a file. */
function onePage(): Plugin {
  return {
    name: 'one-page',
    apply: 'build',
    enforce: 'post',
    generateBundle(_options, bundle) {
      const page = bundle['index.html'];
      if (page?.type !== 'asset') throw new Error('no page');
      let html = String(page.source);
      for (const [name, file] of Object.keys(bundle).map((k) => [k, bundle[k]] as const)) {
        if (file === page) continue;
        if (file.type === 'chunk') {
          const code = file.code.replace(/<\/script/g, '<\\/script');
          html = html.replace(/<script type="module"[^>]*><\/script>/, '').replace('</body>', () => `<script type="module">${code}</script>\n</body>`);
        } else if (name.endsWith('.css')) {
          html = html.replace(/<link rel="stylesheet"[^>]*>/, () => `<style>${String(file.source)}</style>`);
        } else throw new Error(`${name} is not in the page`);
        delete bundle[name];
      }
      page.source = html;
    },
  };
}

export default defineConfig({
  base: './',
  plugins: [react(), onePage()],
  publicDir: false,
  build: { assetsInlineLimit: 100_000_000, target: 'es2020', modulePreload: false },
  test: {
    environment: 'jsdom',
    setupFiles: ['./src/test-setup.ts'],
    include: ['src/**/*.test.{ts,tsx}'],
    restoreMocks: true,
  },
});
