import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

export default defineConfig({
    plugins: [react()],
    build: {
        outDir: 'target/classes/web',
        emptyOutDir: true,
        manifest: true,
        rolldownOptions: { input: ['frontend/main.tsx', 'frontend/about.css'] },
    },
});
