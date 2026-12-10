<script setup lang="ts">
import { computed } from 'vue';
import { Head, Link, useForm } from '@inertiajs/vue3';

const props = defineProps<{ register: boolean; csrfToken: string }>();
const label = computed(() => props.register ? 'Create account' : 'Sign in');
const form = useForm({ email: '', password: '' });

function submit() {
    form.post(props.register ? '/register' : '/sign-in', {
        headers: { 'X-CSRF-Token': props.csrfToken },
        onFinish: () => form.reset('password'),
    });
}
</script>

<template>
    <main class="page">
        <Head :title="label" />
        <header class="page-header"><h1>{{ label }}</h1></header>
        <form class="panel task-form" @submit.prevent="submit">
            <div class="field">
                <label for="email">Email</label>
                <input id="email" v-model="form.email" type="email" required autocomplete="email" />
                <p v-if="form.errors.email" role="alert">{{ form.errors.email }}</p>
            </div>
            <div class="field">
                <label for="password">Password</label>
                <input id="password" v-model="form.password" type="password" required
                    :autocomplete="register ? 'new-password' : 'current-password'" />
            </div>
            <div class="row-actions">
                <button class="button primary" :disabled="form.processing">{{ label }}</button>
                <Link :href="register ? '/sign-in' : '/register'">
                    {{ register ? 'Sign in' : 'Create account' }}
                </Link>
                <Link v-if="!register" href="/forgot-password">Forgot password?</Link>
            </div>
        </form>
    </main>
</template>
