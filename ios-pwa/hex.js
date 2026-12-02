// Port of app/src/main/java/com/hexgrid/launcher/domain/HexGridCalculator.kt (POINTY_TOP).
// Keep the math identical so the iOS grid looks like the Android one.
"use strict";

const Hex = (() => {
  const SQRT3 = Math.sqrt(3);

  function toPixel(q, r, radius) {
    return { x: radius * SQRT3 * (q + r / 2), y: radius * 1.5 * r };
  }

  function ring(q, r) {
    return Math.max(Math.abs(q), Math.abs(r), Math.abs(-q - r));
  }

  // Windmill spiral: center first, then ring by ring counter-clockwise from the right.
  // Each slot carries a colour bucket so sectors of the same colour form "windmill blades".
  function windmillSpiral(maxRings, numBuckets) {
    const dirs = [[-1, 1], [-1, 0], [0, -1], [1, -1], [1, 0], [0, 1]];
    const out = [{ q: 0, r: 0, bucket: -1, ring: 0 }];
    for (let k = 1; k <= maxRings; k++) {
      let q = k, r = 0, pos = 0;
      for (let d = 0; d < 6; d++) {
        for (let s = 0; s < k; s++) {
          const bucket = Math.floor((pos * numBuckets) / (k * 6)) % numBuckets;
          out.push({ q, r, bucket, ring: k });
          q += dirs[d][0];
          r += dirs[d][1];
          pos++;
        }
      }
    }
    return out;
  }

  // Rings needed to hold n slots: 1 + 3k(k+1) >= n
  function ringsFor(n) {
    let k = 0;
    while (1 + 3 * k * (k + 1) < n) k++;
    return k;
  }

  return { toPixel, ring, windmillSpiral, ringsFor, SQRT3 };
})();
