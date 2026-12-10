import Account from './pages/Account';
import Recovery from './pages/Recovery';
import Form from './pages/Form';
import Index from './pages/Index';

const pages = {
    'Account/Form': Account,
    'Account/Recovery': Recovery,
    'Tasks/Index': Index,
    'Tasks/Form': Form,
};

export const appOptions = {
    title: (title: string) => title === 'Tasks' ? title : `${title} | Tasks`,
    resolve: (name: string) => {
        if (!Object.hasOwn(pages, name)) {
            throw new Error(`Unknown page: ${name}`);
        }
        return pages[name as keyof typeof pages];
    },
};
