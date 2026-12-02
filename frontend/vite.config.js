import { defineConfig } from 'vite';

const workerExecArgv = process.allowedNodeEnvironmentFlags?.has('--no-experimental-webstorage')
    ? ['--no-experimental-webstorage']
    : [];

export default defineConfig({
    server: { port: 3000 },
    test: {
        environment: 'jsdom',
        pool: 'forks',
        poolOptions: {
            forks: { execArgv: workerExecArgv }
        }
    }
});
