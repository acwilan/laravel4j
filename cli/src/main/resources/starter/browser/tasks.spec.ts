import { randomUUID } from 'node:crypto';
import { expect, test } from '@playwright/test';

test.beforeEach(async ({ page }) => {
    await page.goto('/register');
    await page.getByLabel('Email').fill(`${randomUUID()}@example.test`);
    await page.getByLabel('Password').fill('Generated test password');
    await page.getByRole('button', { name: 'Create account' }).click();
    await expect(page).toHaveURL(/\/tasks$/);
});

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
