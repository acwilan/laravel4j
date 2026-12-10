<script setup lang="ts">
import { ref } from 'vue';
import { Deferred, Head, Link, router } from '@inertiajs/vue3';

const props = defineProps<{
    taskCount?: number;
    tasks: { id: string; title: string; completed: boolean; createdAt: string | null }[];
    pageNumber: number;
    hasNextPage: boolean;
    csrfToken: string;
}>();
const deleting = ref<string | null>(null);

function remove(id: string) {
    router.delete('/tasks/' + id, {
        headers: { 'X-CSRF-Token': props.csrfToken },
        preserveScroll: true,
        onStart: () => { deleting.value = id; },
        onFinish: () => { deleting.value = null; },
    });
}

function signOut() {
    router.post('/sign-out', {}, { headers: { 'X-CSRF-Token': props.csrfToken } });
}

function refreshCount() {
    router.reload({ only: ['taskCount'] });
}
</script>

<template>
    <main class="page">
        <Head title="Tasks" />
        <header class="page-header">
            <h1>Tasks</h1>
            <div class="row-actions">
                <Link class="button primary" href="/tasks/new">New task</Link>
                <Link href="/email-status">Email verification</Link>
                <button type="button" @click="signOut">Sign out</button>
            </div>
        </header>
        <Deferred data="taskCount">
            <template #fallback><p>Loading task count…</p></template>
            <div class="row-actions">
                <span>Total tasks: {{ taskCount }}</span>
                <button type="button" @click="refreshCount">Refresh task count</button>
            </div>
        </Deferred>
        <p v-if="tasks.length === 0" class="panel empty">No tasks yet.</p>
        <ul v-else class="panel task-list" aria-label="Tasks">
            <li v-for="task in tasks" :key="task.id" class="task-row">
                <div class="task-label">
                    <span class="task-title">{{ task.title }}</span>
                    <span class="status" :class="{ completed: task.completed }">
                        {{ task.completed ? 'Completed' : 'Open' }}
                    </span>
                    <time v-if="task.createdAt" :datetime="task.createdAt">{{ task.createdAt.slice(0, 10) }}</time>
                </div>
                <div class="row-actions">
                    <Link :href="'/tasks/' + task.id + '/edit'" :aria-label="'Edit ' + task.title">Edit</Link>
                    <button type="button" class="delete" :disabled="deleting !== null"
                        :aria-label="'Delete ' + task.title" @click="remove(task.id)">
                        {{ deleting === task.id ? 'Deleting…' : 'Delete' }}
                    </button>
                </div>
            </li>
        </ul>
        <nav v-if="pageNumber > 1 || hasNextPage" class="row-actions" aria-label="Task pages">
            <Link v-if="pageNumber > 1" :href="pageNumber === 2 ? '/tasks' : '/tasks?page=' + (pageNumber - 1)">
                Previous
            </Link>
            <span>Page {{ pageNumber }}</span>
            <Link v-if="hasNextPage" :href="'/tasks?page=' + (pageNumber + 1)">Next</Link>
        </nav>
    </main>
</template>
