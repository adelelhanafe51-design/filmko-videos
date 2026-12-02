// tools/secret_get.mjs <docPath> - print a secret doc's plain fields as JSON, sealed or legacy.
// A secret doc may hold plain fields or one "_c" blob sealed with SEAL_KEY; tools/fs.mjs secretMap
// reads both, so the unseal lives in exactly one place and every reader gets the same answer.
import { fsToken, fsClient, secretMap } from './fs.mjs';

const path = process.argv[2];
if (!path) {
  console.error('usage: secret_get.mjs <docPath>');
  process.exit(2);
}
if (!process.env.FIREBASE_SA) {
  console.error('FIREBASE_SA missing');
  process.exit(2);
}
const { token, project } = await fsToken(process.env.FIREBASE_SA);
const fs = fsClient(token, project);
const doc = await fs.getDoc(path);
if (!doc) {
  console.error('no doc ' + path);
  process.exit(1);
}
const out = secretMap(path, doc, process.env.SEAL_KEY);
if (!Object.keys(out).length) {
  console.error('doc ' + path + ' has no readable fields');
  process.exit(1);
}
console.log(JSON.stringify(out));
