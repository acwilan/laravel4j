import { randomUUID } from 'node:crypto';
import { expect, test, type Page, type Response } from '@playwright/test';

async function register(page: Page) {
    await page.goto('/register');
    await page.getByLabel('Email').fill(`${randomUUID()}@example.test`);
    await page.getByLabel('Password').fill('Generated test password');
    await page.getByRole('button', { name: 'Create account' }).click();
    await expect(page).toHaveURL(/\/tasks$/);
}

test.beforeEach(async ({ page }) => register(page));

test('the task form redirects and displays validation errors once', async ({ page }) => {
    // Given
    await page.goto('/tasks/new');

    // When the user submits an invalid task and reloads the form after seeing the error
    const [invalid] = await Promise.all([
        page.waitForResponse(response => response.request().method() === 'POST'
            && new URL(response.url()).pathname === '/tasks'),
        page.getByRole('button', { name: 'Save task' }).click(),
    ]);
    await expect(page.getByRole('alert')).toHaveText('Enter a title.');
    await page.reload();

    // Then
    expect(invalid.status()).toBe(303);
    expect(invalid.headers().location).toBe('/tasks/new');
    await expect(page).toHaveURL(/\/tasks\/new$/);
    await expect(page.getByRole('alert')).toHaveCount(0);
});

test('the packaged app supports the task lifecycle through Inertia', async ({ page }) => {
    // Given
    const title = `Ship Laravel4j ${Date.now()}`;
    const edited = `${title} updated`;
    const [stylesheet] = await Promise.all([
        page.waitForResponse(/\/assets\/[^/?]+\.css$/),
        page.goto('/'),
    ]);
    await expect(page.getByRole('heading', { name: 'Tasks', exact: true })).toBeVisible();

    await page.evaluate(() => {
        document.documentElement.dataset.inertiaSmoke = 'active';
    });
    // When the user creates, edits, and deletes a task
    await page.getByRole('link', { name: 'New task' }).click();
    await page.getByLabel('Title').fill(title);
    await page.getByRole('button', { name: 'Save task' }).click();

    await page.getByRole('link', { name: `Edit ${title}` }).click();
    await page.getByLabel('Title').fill(edited);
    await page.getByRole('checkbox', { name: 'Completed' }).check();
    await page.getByRole('button', { name: 'Save task' }).click();

    const row = page.getByRole('listitem').filter({ hasText: edited });
    await expect(row.getByText('Completed', { exact: true })).toBeVisible();
    await row.getByRole('button', { name: `Delete ${edited}` }).click();

    // Then
    expect(stylesheet.ok()).toBe(true);
    expect(stylesheet.headers()['content-type']).toContain('text/css');
    await expect(row).toHaveCount(0);
    await expect(page.locator('html')).toHaveAttribute('data-inertia-smoke', 'active');
});

test('verification links use the URL fragment and show rejected link errors', async ({ page }) => {
    // Given
    const token = 'A'.repeat(43);
    await page.goto(`/verify-email#${token}`);
    await expect(page).toHaveURL(/\/verify-email$/);

    // When
    const [verification] = await Promise.all([
        page.waitForRequest(request => request.method() === 'POST'
            && new URL(request.url()).pathname === '/verify-email'),
        page.getByRole('button', { name: 'Verify email' }).click(),
    ]);

    // Then
    expect(new URL(verification.url()).search).toBe('');
    expect(verification.postDataJSON()).toEqual({ token });
    await expect(page.getByRole('alert')).toHaveText('This link is invalid or has expired.');
});

test('independent accounts can manage only their own tasks', async ({ page, browser, baseURL }) => {
    // Given two signed-in accounts with separate browser storage
    const otherContext = await browser.newContext({ baseURL });
    try {
        const other = await otherContext.newPage();
        await register(other);
        const accounts = [
            { page, title: `First ${randomUUID()}` },
            { page: other, title: `Second ${randomUUID()}` },
        ];
        const tasks = [];
        for (const account of accounts) {
            await account.page.getByRole('link', { name: 'New task' }).click();
            await account.page.getByLabel('Title').fill(account.title);
            await account.page.getByRole('button', { name: 'Save task' }).click();
            const edit = account.page.getByRole('link', { name: `Edit ${account.title}` });
            await expect(edit).toBeVisible();
            const editPath = (await edit.getAttribute('href'))!;
            tasks.push({ ...account, editPath, path: editPath.replace(/\/edit$/, '') });
        }

        // When both accounts try to access the other task before editing their own
        for (const [own, foreign] of [[tasks[0], tasks[1]], [tasks[1], tasks[0]]]) {
            await own.page.goto('/tasks');
            await expect(own.page.getByText(foreign.title, { exact: true })).toHaveCount(0);
            const deniedWrites = await own.page.evaluate(async (path) => {
                const script = document.querySelector('script[data-page="app"]')!;
                const { props } = JSON.parse(script.textContent!);
                const results = [];
                for (const method of ['PATCH', 'DELETE']) {
                    const response = await fetch(path, {
                        method,
                        headers: { 'X-CSRF-Token': props.csrfToken, 'Content-Type': 'application/json' },
                        body: JSON.stringify({ title: 'Foreign edit', completed: true }),
                    });
                    results.push(response.status);
                }
                return results;
            }, foreign.path);
            const deniedRead = await own.page.goto(foreign.editPath);
            expect(deniedWrites).toEqual([404, 404]);
            expect(deniedRead?.status()).toBe(404);

            await own.page.goto('/tasks');
            await own.page.getByRole('link', { name: `Edit ${own.title}` }).click();
            await expect(own.page.getByLabel('Title')).toHaveValue(own.title);
            await own.page.getByLabel('Title').fill(`${own.title} edited`);
            await own.page.getByRole('button', { name: 'Save task' }).click();
        }

        // Then both tasks still exist with only their owners' edits, and each owner can delete theirs
        for (const task of tasks) {
            await task.page.reload();
            const edited = `${task.title} edited`;
            const remove = task.page.getByRole('button', { name: `Delete ${edited}` });
            await expect(remove).toBeVisible();
            await remove.click();
            await expect(task.page.getByText(edited, { exact: true })).toHaveCount(0);
        }
    } finally {
        await otherContext.close();
    }
});

test('the task index links between pages', async ({ page }) => {
    // Given
    const csrfToken = await page.locator('script[data-page="app"]').evaluate(
        script => JSON.parse(script.textContent!).props.csrfToken,
    );
    for (let number = 1; number <= 21; number++) {
        const response = await page.request.post('/tasks', {
            headers: { 'X-CSRF-Token': csrfToken, 'X-Inertia': 'true' },
            data: { title: `Task ${String(number).padStart(2, '0')}`, completed: false },
            maxRedirects: 0,
        });
        expect(response.status()).toBe(303);
    }
    await page.reload();

    // When
    await page.getByRole('link', { name: 'Next' }).click();

    // Then
    await expect(page).toHaveURL(/\/tasks\?page=2$/);
    await expect(page.getByRole('listitem')).toHaveCount(1);
    const lastTask = page.getByRole('listitem').filter({ hasText: 'Task 21' });
    await expect(lastTask.locator('time')).toHaveAttribute('datetime', /Z$/);
    await expect(page.getByRole('link', { name: 'Previous' })).toHaveAttribute('href', '/tasks');
    await expect(page.getByRole('link', { name: 'Next' })).toHaveCount(0);
});

test('loads deferred props and reloads only the task count', async ({ page }) => {
    // Given
    const taskPage = '/tasks?protocol=partial';
    const taskCountReload = (response: Response) => {
        const url = new URL(response.url());
        return url.pathname + url.search === taskPage
            && response.request().headers()['x-inertia-partial-component'] === 'Tasks/Index'
            && response.request().headers()['x-inertia-partial-data'] === 'taskCount';
    };
    const nextTaskCount = () => page.waitForResponse(taskCountReload).then(async (response) => ({
        status: response.status(),
        data: await response.json(),
    }));

    // When the official client boots from the document and then reloads one prop
    const [deferred, html] = await Promise.all([
        nextTaskCount(),
        page.goto(taskPage).then(response => response!.text()),
    ]);
    await expect(page.getByText('Total tasks: 0')).toBeVisible();
    const [reloaded] = await Promise.all([
        nextTaskCount(),
        page.getByRole('button', { name: 'Refresh task count' }).click(),
    ]);

    // Then
    if (process.env.PLAYWRIGHT_EXPECT_SSR === 'true') {
        expect(html).toContain('data-server-rendered');
        expect(html).toContain('<h1>Tasks</h1>');
    } else {
        expect(html).toContain('<div id="app"></div>');
    }
    for (const { status, data } of [deferred, reloaded]) {
        expect(status).toBe(200);
        expect(data.props).toEqual({ taskCount: 0, csrfToken: expect.any(String), errors: {} });
        expect(data.deferredProps).toBeUndefined();
    }
    await expect(page.getByText('No tasks yet.')).toBeVisible();
});
