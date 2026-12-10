import type { DefineComponent } from 'vue';

const pages = import.meta.glob<DefineComponent>('./pages/**/*.vue', { import: 'default' });

export const appOptions = {
    title: (title: string) => title === 'Tasks' ? title : `${title} | Tasks`,
    resolve: (name: string) => {
        const load = pages[`./pages/${name}.vue`];
        if (!load) {
            throw new Error(`Unknown page: ${name}`);
        }
        return load();
    },
};
