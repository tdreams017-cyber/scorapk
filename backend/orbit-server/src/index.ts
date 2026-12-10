import { createOrbitServer } from './server.ts';

const port = Number(process.env.PORT ?? 8443);
const dbPath = process.env.ORBIT_DB_PATH ?? 'data/orbit.sqlite';
const uploadDir = process.env.ORBIT_UPLOAD_DIR ?? 'data/transfers';

const { server } = createOrbitServer({ port, dbPath, uploadDir });

server.listen(port, '0.0.0.0', () => {
  console.log(`ORBIT CONTROL unified backend listening on 0.0.0.0:${port}`);
});
