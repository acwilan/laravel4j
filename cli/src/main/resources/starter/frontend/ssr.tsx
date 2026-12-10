import { createInertiaApp } from '@inertiajs/react';
import createServer from '@inertiajs/react/server';
import { renderToString } from 'react-dom/server';
import { appOptions } from './appOptions';

createServer((page) => createInertiaApp({
    ...appOptions,
    page,
    render: renderToString,
    setup: ({ App, props }) => <App {...props} />,
}), { host: '127.0.0.1' });
