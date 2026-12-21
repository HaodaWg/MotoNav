import fs from 'node:fs';
import { MANUAL } from './manual_parts.mjs';
fs.writeFileSync(new URL('./manual_shapes.json', import.meta.url), JSON.stringify(MANUAL));
console.log('manual_shapes.json written');
