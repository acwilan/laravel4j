import { Head, Link, useForm } from '@inertiajs/react';
import { useEffect, useState } from 'react';
import type { SubmitEvent } from 'react';

type Mode = 'forgot' | 'reset' | 'verify' | 'resend' | 'complete';

const actions = {
    forgot: { title: 'Forgot password', submit: 'Send reset link', path: '/forgot-password' },
    reset: { title: 'Reset password', submit: 'Update password', path: '/reset-password' },
    verify: { title: 'Verify email', submit: 'Verify email', path: '/verify-email' },
    resend: { title: 'Email verification', submit: 'Send verification link', path: '/email-status' },
};

type Props = { mode: Mode; message: string; csrfToken: string; errors: Record<string, string> };

export default function Recovery(props: Props) {
    return <RecoveryForm key={props.mode} {...props} />;
}

function RecoveryForm({ mode, message, csrfToken, errors }: Props) {
    const linkPage = mode === 'reset' || mode === 'verify';
    const [token, setToken] = useState<string | null>(null);
    const form = useForm({ email: '', password: '' });
    const action = mode === 'complete' ? null : actions[mode];
    const title = action?.title ?? message;

    useEffect(() => {
        if (!linkPage) {
            return;
        }
        const hash = window.location.hash;
        setToken(hash.slice(1));
        if (hash) {
            window.history.replaceState(window.history.state, '', window.location.pathname);
        }
    }, [linkPage]);

    function submit(event: SubmitEvent<HTMLFormElement>) {
        event.preventDefault();
        if (!action || (linkPage && !token)) {
            return;
        }
        form.transform(({ email, password }) => {
            switch (mode) {
                case 'forgot': return { email };
                case 'reset': return { token, password };
                case 'verify': return { token };
                default: return {};
            }
        });
        form.post(action.path, {
            headers: { 'X-CSRF-Token': csrfToken },
            onFinish: () => form.reset('password'),
        });
    }

    return (
        <main className="page">
            <Head title={title} />
            <header className="page-header"><h1>{title}</h1></header>
            <section className="panel task-form">
                {action && message && <p role="status">{message}</p>}
                {errors.token && <p role="alert">{errors.token}</p>}
                {errors.password && <p role="alert">{errors.password}</p>}
                {linkPage && token === '' && <p role="alert">Open the link from your email to continue.</p>}
                {action && (!linkPage || token) && (
                    <form className="task-form" onSubmit={submit}>
                        {mode === 'forgot' && (
                            <div className="field">
                                <label htmlFor="email">Email</label>
                                <input id="email" type="email" required autoComplete="email" maxLength={254}
                                    value={form.data.email} onChange={event => form.setData('email', event.target.value)} />
                            </div>
                        )}
                        {mode === 'reset' && (
                            <div className="field">
                                <label htmlFor="password">New password</label>
                                <input id="password" type="password" required autoComplete="new-password"
                                    value={form.data.password} onChange={event => form.setData('password', event.target.value)} />
                            </div>
                        )}
                        <div className="row-actions">
                            <button className="button primary" disabled={form.processing}>{action.submit}</button>
                        </div>
                    </form>
                )}
                <div className="row-actions">
                    {mode === 'reset' && <Link href="/forgot-password">Request another link</Link>}
                    {(mode === 'verify' || mode === 'resend' || mode === 'complete') && <Link href="/tasks">Tasks</Link>}
                    <Link href="/sign-in">Sign in</Link>
                </div>
            </section>
        </main>
    );
}
