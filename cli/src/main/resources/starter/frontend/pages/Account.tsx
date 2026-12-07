import { Head, Link, useForm } from '@inertiajs/react';
import type { SubmitEvent } from 'react';

type Props = {
    register: boolean;
    csrfToken: string;
};

export default function Account(props: Props) {
    return <AccountForm key={String(props.register)} {...props} />;
}

function AccountForm({ register, csrfToken }: Props) {
    const label = register ? 'Create account' : 'Sign in';
    const form = useForm({ email: '', password: '' });

    function submit(event: SubmitEvent<HTMLFormElement>) {
        event.preventDefault();
        form.post(register ? '/register' : '/sign-in', {
            headers: { 'X-CSRF-Token': csrfToken },
            onFinish: () => form.reset('password'),
        });
    }

    return (
        <main className="page">
            <Head title={label} />
            <header className="page-header"><h1>{label}</h1></header>
            <form className="panel task-form" onSubmit={submit}>
                <div className="field">
                    <label htmlFor="email">Email</label>
                    <input id="email" type="email" required autoComplete="email"
                        value={form.data.email} onChange={event => form.setData('email', event.target.value)} />
                    {form.errors.email && <p role="alert">{form.errors.email}</p>}
                </div>
                <div className="field">
                    <label htmlFor="password">Password</label>
                    <input id="password" type="password" required
                        autoComplete={register ? 'new-password' : 'current-password'}
                        value={form.data.password} onChange={event => form.setData('password', event.target.value)} />
                </div>
                <div className="row-actions">
                    <button className="button primary" disabled={form.processing}>{label}</button>
                    <Link href={register ? '/sign-in' : '/register'}>
                        {register ? 'Sign in' : 'Create account'}
                    </Link>
                    {!register && <Link href="/forgot-password">Forgot password?</Link>}
                </div>
            </form>
        </main>
    );
}
