import { Head, Link, useForm } from '@inertiajs/react';
import type { SubmitEvent } from 'react';
import type { Task } from './Index';

type Props = {
    task?: Task;
    csrfToken: string;
};

export default function Form(props: Props) {
    return <TaskForm key={props.task?.id ?? 'new'} {...props} />;
}

function TaskForm({ task, csrfToken }: Props) {
    const label = task ? 'Edit task' : 'New task';
    const form = useForm({ title: task?.title ?? '', completed: task?.completed ?? false });

    function save(event: SubmitEvent<HTMLFormElement>) {
        event.preventDefault();
        const options = { headers: { 'X-CSRF-Token': csrfToken } };
        if (task) {
            form.patch(`/tasks/${task.id}`, options);
        } else {
            form.post('/tasks', options);
        }
    }

    return (
        <main className="page">
            <Head title={label} />
            <Link className="back" href="/tasks">All tasks</Link>
            <header className="page-header"><h1>{label}</h1></header>
            <form className="panel task-form" onSubmit={save} noValidate>
                <div className="field">
                    <label htmlFor="task-title">Title</label>
                    <input id="task-title" name="title" type="text" required autoComplete="off"
                        value={form.data.title} onChange={(event) => form.setData('title', event.target.value)}
                        aria-invalid={Boolean(form.errors.title)}
                        aria-describedby={form.errors.title ? 'task-title-error' : undefined} />
                    {form.errors.title && <p id="task-title-error" role="alert">{form.errors.title}</p>}
                </div>
                <label className="checkbox">
                    <input type="checkbox" name="completed" checked={form.data.completed}
                        onChange={(event) => form.setData('completed', event.target.checked)} />
                    Completed
                </label>
                {form.errors.completed && <p role="alert">{form.errors.completed}</p>}
                <div className="row-actions">
                    <button className="button primary" disabled={form.processing}>
                        {form.processing ? 'Saving…' : 'Save task'}
                    </button>
                    <Link href="/tasks">Cancel</Link>
                </div>
            </form>
        </main>
    );
}
