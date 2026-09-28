import { createServer, parseConfig } from './app.mjs';

const config = parseConfig();
createServer(config).listen(config.port, '0.0.0.0', () => {
  process.stdout.write(`alertbridge listening on ${config.port}\n`);
});
