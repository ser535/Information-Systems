import { spawn } from 'node:child_process';
import { createServer } from 'node:net';
const host = '127.0.0.1';
const probe = createServer();
probe.once('error', () => {
  console.error('Порт 4311 занят. Остановите предыдущий запуск LexFlow.');
  process.exitCode = 1;
});
probe.listen(4311, host, () =>
  probe.close(() => {
    const demo = spawn(process.execPath, ['demo/server.ts'], {
      stdio: 'inherit',
      env: { ...process.env, PORT: '4311' },
    });
    const ng = spawn(
      process.execPath,
      [
        'node_modules/@angular/cli/bin/ng.js',
        'serve',
        '--proxy-config',
        'proxy.json',
        '--host',
        host,
        '--port',
        '5173',
      ],
      { stdio: 'inherit' },
    );
    function stop() {
      demo.kill();
      ng.kill();
    }
    process.once('SIGINT', stop);
    process.once('SIGTERM', stop);
    ng.once('exit', (code) => {
      demo.kill();
      process.exitCode = code || 0;
    });
    demo.once('exit', () => ng.kill());
  }),
);
