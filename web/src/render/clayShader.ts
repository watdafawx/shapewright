// Clay view shader patch for the voxel MeshBasicMaterial (string edits only: no three import, so a script can compile
// the assembled shader headlessly). Runs after VoxelView.injectHighlight, which declares the `bid` attribute.
//
// The face normal comes from screen-space derivatives of the world position, so the mesh needs no normal attribute and
// nothing is rebuilt. uClayMode: 1 = clay, 2 = by part, 3 = normals.

import { MAX_CLAY_BOXES } from './envLogic';

export const CLAY_VERTEX_DECL = `varying vec3 vClayPos;
varying float vClayId;
`;

export const CLAY_VERTEX_MAIN = `
  vClayPos = (modelMatrix * vec4(transformed, 1.0)).xyz;
  vClayId = bid;`;

export const CLAY_FRAGMENT_DECL = `uniform float uClayMode;
uniform vec3 uClayBase;
uniform vec3 uClayMain;
uniform sampler2D uClayPal;
uniform int uClayBoxCount;
uniform vec3 uClayBoxLo[${MAX_CLAY_BOXES}];
uniform vec3 uClayBoxHi[${MAX_CLAY_BOXES}];
uniform vec3 uClayBoxCol[${MAX_CLAY_BOXES}];
varying vec3 vClayPos;
varying float vClayId;
`;

export const CLAY_FRAGMENT_MAIN = `
  {
    vec3 cn = cross(dFdx(vClayPos), dFdy(vClayPos));
    cn = dot(cn, cn) > 1e-20 ? normalize(cn) : vec3(0.0, 1.0, 0.0);
    if (dot(cn, cameraPosition - vClayPos) < 0.0) cn = -cn;
    vec3 nOut = gl_FrontFacing ? cn : -cn;
    vec3 an = abs(nOut);
    float sh = (an.y >= an.x && an.y >= an.z) ? (nOut.y >= 0.0 ? 1.0 : 0.5) : (an.x >= an.z ? 0.72 : 0.86);
    vec3 cc = uClayBase;
    if (uClayMode > 2.5) {
      cc = nOut * 0.5 + 0.5;
      sh = 1.0;
    } else if (uClayMode > 1.5) {
      if (uClayBoxCount > 0) {
        vec3 vox = floor(vClayPos - nOut * 0.5);
        cc = uClayMain;
        for (int i = 0; i < ${MAX_CLAY_BOXES}; i++) {
          if (i >= uClayBoxCount) break;
          if (all(greaterThanEqual(vox, uClayBoxLo[i])) && all(lessThanEqual(vox, uClayBoxHi[i]))) cc = uClayBoxCol[i];
        }
      } else {
        int ci = int(vClayId + 0.5);
        cc = texelFetch(uClayPal, ivec2(ci & 255, ci >> 8), 0).rgb;
      }
    }
    diffuseColor.rgb = cc * sh;
  }`;

/** Patch a MeshBasicMaterial shader (onBeforeCompile) for the clay view, sharing `uniforms` (live values). */
export function injectClay(
  shader: { uniforms: Record<string, { value: unknown }>; vertexShader: string; fragmentShader: string },
  uniforms: Record<string, { value: unknown }>,
): void {
  Object.assign(shader.uniforms, uniforms);
  shader.vertexShader = shader.vertexShader
    .replace('void main() {', `${CLAY_VERTEX_DECL}void main() {`)
    .replace('#include <project_vertex>', `#include <project_vertex>${CLAY_VERTEX_MAIN}`);
  shader.fragmentShader = shader.fragmentShader
    .replace('void main() {', `${CLAY_FRAGMENT_DECL}void main() {`)
    .replace('#include <color_fragment>', `#include <color_fragment>${CLAY_FRAGMENT_MAIN}`);
}
