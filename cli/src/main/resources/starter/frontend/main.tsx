import { createInertiaApp } from '@inertiajs/react';
import { createRoot } from 'react-dom/client';
import Account from './pages/Account';
import Recovery from './pages/Recovery';
import Form from './pages/Form';
import Index from './pages/Index';
import './styles.css';

const pages = {
    'Account/Form': Account,
    'Account/Recovery': Recovery,
    'Tasks/Index': Index,
    'Tasks/Form': Form,
};

void createInertiaApp({
    title: (title) => title === 'Tasks' ? title : `${title} | Tasks`,
    resolve: (name) => {
        if (!Object.hasOwn(pages, name)) {
            throw new Error(`Unknown page: ${name}`);
        }
        return pages[name as keyof typeof pages];
    },
    setup: ({ el, App, props }) => createRoot(el).render(<App {...props} />),
});
