import { createInertiaApp } from '@inertiajs/vue3';
import createServer from '@inertiajs/vue3/server';
import { renderToString } from 'vue/server-renderer';
import { createSSRApp, h } from 'vue';
import { appOptions } from './appOptions';

createServer((page) => createInertiaApp({
    ...appOptions,
    page,
    render: renderToString,
    setup: ({ App, props, plugin }) => createSSRApp({ render: () => h(App, props) }).use(plugin),
}), { host: '127.0.0.1' });
