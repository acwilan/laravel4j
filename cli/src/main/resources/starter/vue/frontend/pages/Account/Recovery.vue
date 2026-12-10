<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { Head, Link, router, useForm } from '@inertiajs/vue3';

const actions = {
    forgot: { title: 'Forgot password', submit: 'Send reset link', path: '/forgot-password' },
    reset: { title: 'Reset password', submit: 'Update password', path: '/reset-password' },
    verify: { title: 'Verify email', submit: 'Verify email', path: '/verify-email' },
    resend: { title: 'Email verification', submit: 'Send verification link', path: '/email-status' },
};
const props = defineProps<{
    mode: keyof typeof actions | 'complete';
    message: string;
    csrfToken: string;
    errors: Record<string, string>;
}>();
const linkPage = computed(() => props.mode === 'reset' || props.mode === 'verify');
const action = computed(() => props.mode === 'complete' ? null : actions[props.mode]);
const title = computed(() => action.value?.title ?? props.message);
const token = ref<string | null>(null);
const form = useForm({ email: '', password: '' });

function readToken() {
    token.value = null;
    if (linkPage.value) {
        const hash = window.location.hash;
        token.value = hash.slice(1);
        if (hash) {
            router.replace({
                url: window.location.pathname + window.location.search,
                preserveScroll: true,
                preserveState: true,
            });
        }
    }
}

onMounted(readToken);
watch(() => props.mode, () => {
    form.reset();
    readToken();
});

function submit() {
    if (!action.value || (linkPage.value && !token.value)) {
        return;
    }
    form.transform(({ email, password }) => {
        switch (props.mode) {
            case 'forgot': return { email };
            case 'reset': return { token: token.value, password };
            case 'verify': return { token: token.value };
            default: return {};
        }
    });
    form.post(action.value.path, {
        headers: { 'X-CSRF-Token': props.csrfToken },
        onFinish: () => form.reset('password'),
    });
}
</script>

<template>
    <main class="page">
        <Head :title="title" />
        <header class="page-header"><h1>{{ title }}</h1></header>
        <section class="panel task-form">
            <p v-if="action && message" role="status">{{ message }}</p>
            <p v-if="errors.token" role="alert">{{ errors.token }}</p>
            <p v-if="errors.password" role="alert">{{ errors.password }}</p>
            <p v-if="linkPage && token === ''" role="alert">Open the link from your email to continue.</p>
            <form v-if="action && (!linkPage || token)" class="task-form" @submit.prevent="submit">
                <div v-if="mode === 'forgot'" class="field">
                    <label for="email">Email</label>
                    <input id="email" v-model="form.email" type="email" required autocomplete="email" maxlength="254" />
                </div>
                <div v-if="mode === 'reset'" class="field">
                    <label for="password">New password</label>
                    <input id="password" v-model="form.password" type="password" required autocomplete="new-password" />
                </div>
                <div class="row-actions">
                    <button class="button primary" :disabled="form.processing">{{ action.submit }}</button>
                </div>
            </form>
            <div class="row-actions">
                <Link v-if="mode === 'reset'" href="/forgot-password">Request another link</Link>
                <Link v-if="mode === 'verify' || mode === 'resend' || mode === 'complete'" href="/tasks">Tasks</Link>
                <Link href="/sign-in">Sign in</Link>
            </div>
        </section>
    </main>
</template>
