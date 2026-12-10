import vue from '@vitejs/plugin-vue';
import { defineConfig } from 'vite';

export default defineConfig({
    plugins: [vue()],
    build: {
        outDir: 'target/classes/web',
        emptyOutDir: true,
        manifest: true,
        rolldownOptions: { input: ['frontend/main.ts', 'frontend/about.css'] },
    },
});
