import { defineConfig, devices } from '@playwright/test';

const port = Number(process.env.PLAYWRIGHT_PORT ?? '18080');
const baseURL = `http://127.0.0.1:${port}`;

export default defineConfig({
    testDir: './browser',
    use: { baseURL, ...devices['Desktop Chrome'] },
    webServer: {
        command: 'java -jar target/{{APP_NAME}}.jar',
        url: `${baseURL}/tasks`,
        env: { HTTP_HOST: '127.0.0.1', HTTP_PORT: String(port) },
        reuseExistingServer: false,
    },
});
