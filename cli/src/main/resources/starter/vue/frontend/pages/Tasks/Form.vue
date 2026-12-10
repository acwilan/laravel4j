<script setup lang="ts">
import { computed } from 'vue';
import { Head, Link, useForm } from '@inertiajs/vue3';

const props = defineProps<{
    task?: { id: string; title: string; completed: boolean };
    csrfToken: string;
}>();
const label = computed(() => props.task ? 'Edit task' : 'New task');
const form = useForm({ title: props.task?.title ?? '', completed: props.task?.completed ?? false });

function save() {
    const options = { headers: { 'X-CSRF-Token': props.csrfToken } };
    if (props.task) {
        form.patch('/tasks/' + props.task.id, options);
    } else {
        form.post('/tasks', options);
    }
}
</script>

<template>
    <main class="page">
        <Head :title="label" />
        <Link class="back" href="/tasks">All tasks</Link>
        <header class="page-header"><h1>{{ label }}</h1></header>
        <form class="panel task-form" novalidate @submit.prevent="save">
            <div class="field">
                <label for="task-title">Title</label>
                <input id="task-title" v-model="form.title" name="title" type="text" required autocomplete="off"
                    :aria-invalid="Boolean(form.errors.title)"
                    :aria-describedby="form.errors.title ? 'task-title-error' : undefined" />
                <p v-if="form.errors.title" id="task-title-error" role="alert">{{ form.errors.title }}</p>
            </div>
            <label class="checkbox">
                <input v-model="form.completed" type="checkbox" name="completed" />
                Completed
            </label>
            <p v-if="form.errors.completed" role="alert">{{ form.errors.completed }}</p>
            <div class="row-actions">
                <button class="button primary" :disabled="form.processing">
                    {{ form.processing ? 'Saving…' : 'Save task' }}
                </button>
                <Link href="/tasks">Cancel</Link>
            </div>
        </form>
    </main>
</template>
