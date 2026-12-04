import { expect, test } from '@playwright/test';

test('the packaged app validates and saves tasks in the browser', async ({ page }) => {
    const title = `Ship Laravel4j ${Date.now()}`;
    const edited = `${title} updated`;
    const [stylesheet] = await Promise.all([
        page.waitForResponse(/\/assets\/[^/?]+\.css$/),
        page.goto('/'),
    ]);
    expect(stylesheet.ok()).toBe(true);
    expect(stylesheet.headers()['content-type']).toContain('text/css');
    await expect(page.getByRole('heading', { name: 'Tasks', exact: true })).toBeVisible();

    await page.evaluate(() => {
        document.documentElement.dataset.inertiaSmoke = 'active';
    });
    await page.getByRole('link', { name: 'New task' }).click();
    await expect(page.locator('html')).toHaveAttribute('data-inertia-smoke', 'active');

    await page.getByRole('button', { name: 'Save task' }).click();
    await expect(page.getByRole('alert')).toHaveText('Enter a title.');
    await page.getByLabel('Title').fill(title);
    await page.getByRole('button', { name: 'Save task' }).click();

    await page.getByRole('link', { name: `Edit ${title}` }).click();
    await page.getByLabel('Title').fill(edited);
    await page.getByRole('checkbox', { name: 'Completed' }).check();
    await page.getByRole('button', { name: 'Save task' }).click();

    const row = page.getByRole('listitem').filter({ hasText: edited });
    await expect(row.getByText('Completed', { exact: true })).toBeVisible();
    await row.getByRole('button', { name: `Delete ${edited}` }).click();
    await expect(row).toHaveCount(0);
    await expect(page.locator('html')).toHaveAttribute('data-inertia-smoke', 'active');
});
