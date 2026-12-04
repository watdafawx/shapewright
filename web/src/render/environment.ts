// Viewport backdrop: one fullscreen triangle with a small sky shader, drawn first with no depth test or write, so the
// model, grid, axes, gizmos and brush ring always draw over it and picking never sees it.
//
// The sky colour follows the view direction (perspective and the narrow-lens "orthographic" mode alike: the sky uses at
// least the perspective lens, so it fills the screen and looks the same in both). The optional ground is not geometry:
// the same pass intersects the real camera ray with the floor plane under the content, so it can never z-fight with the
// grid or the model. Fog and the contact shadow touch only that ground; the model's colours are left alone.
//
// Render on demand is kept: uniforms are set once per drawn frame, and only "Animate clouds" asks for more frames.

import * as THREE from 'three';
import { hexToRgb, presetInfo, skyLook, type EnvSettings, DEFAULT_ENV } from './envLogic';

export const SKY_VERTEX = /* glsl */ `
uniform vec3 uFwd;
uniform vec3 uRight;
uniform vec3 uUp;
uniform float uSkyK;
varying vec3 vRay;
varying vec3 vSky;
varying vec2 vUv;
void main() {
  vec2 p = position.xy;
  vUv = p * 0.5 + 0.5;
  vec3 off = p.x * uRight + p.y * uUp;
  vRay = uFwd + off;
  vSky = uFwd + off * uSkyK;
  gl_Position = vec4(p, 0.999, 1.0);
}
`;

export const SKY_FRAGMENT = /* glsl */ `
uniform vec3 uZenith;
uniform vec3 uHorizon;
uniform vec3 uNadir;
uniform float uScreen;
uniform float uVignette;
uniform vec3 uSunDir;
uniform vec3 uSunCol;
uniform float uSunCos;
uniform float uGlow;
uniform float uClouds;
uniform vec3 uCloudCol;
uniform float uStars;
uniform float uStarsLow;
uniform float uTime;
uniform float uGround;
uniform vec3 uGroundCol;
uniform float uFloorY;
uniform vec2 uCenter;
uniform vec2 uHalf;
uniform float uRadius;
uniform float uFog;
uniform vec3 uCam;
varying vec3 vRay;
varying vec3 vSky;
varying vec2 vUv;

float hash12(vec2 p) {
  vec3 p3 = fract(vec3(p.xyx) * 0.1031);
  p3 += dot(p3, p3.yzx + 33.33);
  return fract((p3.x + p3.y) * p3.z);
}
float hash13(vec3 p3) {
  p3 = fract(p3 * 0.1031);
  p3 += dot(p3, p3.zyx + 31.32);
  return fract((p3.x + p3.y) * p3.z);
}
float vnoise(vec2 p) {
  vec2 i = floor(p);
  vec2 f = fract(p);
  vec2 u = f * f * (3.0 - 2.0 * f);
  float a = hash12(i);
  float b = hash12(i + vec2(1.0, 0.0));
  float c = hash12(i + vec2(0.0, 1.0));
  float d = hash12(i + vec2(1.0, 1.0));
  return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}
float fbm(vec2 p) {
  float s = 0.0;
  float a = 0.5;
  for (int i = 0; i < 4; i++) {
    s += a * vnoise(p);
    p = p * 2.03 + vec2(1.7, 9.2);
    a *= 0.5;
  }
  return s;
}

vec3 skyColor(vec3 d) {
  float t = mix(d.y, vUv.y * 2.0 - 1.0, uScreen);
  vec3 col;
  if (t >= 0.0) col = mix(uHorizon, uZenith, pow(clamp(t, 0.0, 1.0), 0.55));
  else col = mix(uHorizon, uNadir, pow(clamp(-t, 0.0, 1.0), 0.45));
  float sd = dot(d, uSunDir);
  if (uGlow > 0.0) {
    float above = smoothstep(-0.03, 0.02, d.y);
    float disc = smoothstep(uSunCos, uSunCos + 0.0002, sd);
    float s0 = max(sd, 0.0);
    float glow = pow(s0, 24.0) * 0.45 + pow(s0, 400.0) * 0.6;
    col += uSunCol * (disc * 1.2 + glow * uGlow) * above;
  }
  if (uClouds > 0.0 && d.y > 0.0) {
    vec2 p = d.xz / (d.y + 0.12) * 1.6 + vec2(uTime * 0.025, uTime * 0.01);
    float n = fbm(p);
    float lo = 1.0 - uClouds;
    float c = smoothstep(lo, lo + 0.25, n) * smoothstep(0.0, 0.2, d.y);
    vec3 cc = uCloudCol * (0.78 + 0.3 * n) + uSunCol * 0.18 * pow(max(sd, 0.0), 6.0);
    col = mix(col, cc, c * 0.9);
  }
  if (uStars > 0.0) {
    vec3 p = d * 220.0;
    vec3 cell = floor(p);
    float h = hash13(cell);
    if (h > 0.975) {
      vec3 o = vec3(hash13(cell + 11.3), hash13(cell + 27.1), hash13(cell + 41.7)) * 0.6 + 0.2;
      float s = 1.0 - smoothstep(0.0, 0.16, length(fract(p) - o));
      float low = max(uStarsLow, smoothstep(-0.02, 0.2, d.y));
      col += vec3(s * (h - 0.975) * 40.0 * uStars * low);
    }
  }
  vec2 q = vUv - 0.5;
  col *= 1.0 - uVignette * dot(q, q) * 1.2;
  return col;
}

void main() {
  vec3 col = skyColor(normalize(vSky));
  if (uGround > 0.5) {
    vec3 r = normalize(vRay);
    if (r.y < -0.0001 && uCam.y > uFloorY) {
      float t = (uFloorY - uCam.y) / r.y;
      vec3 hit = uCam + r * t;
      vec2 rel = hit.xz - uCenter;
      float dist = length(rel);
      float edge = 1.0 - smoothstep(uRadius * 0.45, uRadius, dist);
      vec3 g = uGroundCol * (0.94 + 0.08 * vnoise(hit.xz * 0.37) + 0.04 * vnoise(hit.xz * 1.9));
      vec2 b = abs(rel) - uHalf;
      float sdf = length(max(b, 0.0)) + min(max(b.x, b.y), 0.0);
      float soft = max(1.5, 0.35 * min(uHalf.x, uHalf.y) + 1.0);
      g *= 1.0 - (1.0 - smoothstep(-soft * 0.6, soft, sdf)) * 0.42;
      float fog = 1.0 - exp(-dist * uFog);
      g = mix(g, uHorizon, fog * 0.85);
      col = mix(col, g, edge);
    }
  }
  col += (hash12(gl_FragCoord.xy) - 0.5) / 255.0;
  gl_FragColor = vec4(col, 1.0);
}
`;

const v3 = (hex: number): THREE.Vector3 => new THREE.Vector3(...hexToRgb(hex));
/** the sky never uses a narrower lens than this (half angle), so the narrow "orthographic" lens still shows a sky */
const SKY_MIN_HALF_FOV = THREE.MathUtils.degToRad(45 / 2);

export class Environment {
  readonly mesh: THREE.Mesh;
  readonly material: THREE.ShaderMaterial;
  private settings: EnvSettings = { ...DEFAULT_ENV };
  private bg = 0x12151a;
  private failed = false;
  private checked = false;
  private lastT = 0;
  private u: Record<string, THREE.IUniform>;
  private tmp = new THREE.Vector3();

  constructor() {
    this.u = {
      uFwd: { value: new THREE.Vector3(0, 0, -1) }, uRight: { value: new THREE.Vector3(1, 0, 0) }, uUp: { value: new THREE.Vector3(0, 1, 0) },
      uSkyK: { value: 1 }, uCam: { value: new THREE.Vector3() },
      uZenith: { value: v3(0) }, uHorizon: { value: v3(0) }, uNadir: { value: v3(0) }, uScreen: { value: 0 }, uVignette: { value: 0 },
      uSunDir: { value: new THREE.Vector3(0, 1, 0) }, uSunCol: { value: v3(0xffffff) }, uSunCos: { value: 1 }, uGlow: { value: 0 },
      uClouds: { value: 0 }, uCloudCol: { value: v3(0xffffff) }, uStars: { value: 0 }, uStarsLow: { value: 0 }, uTime: { value: 0 },
      uGround: { value: 0 }, uGroundCol: { value: v3(0x808080) }, uFloorY: { value: 0 }, uCenter: { value: new THREE.Vector2() },
      uHalf: { value: new THREE.Vector2(4, 4) }, uRadius: { value: 64 }, uFog: { value: 0.02 },
    };
    this.material = new THREE.ShaderMaterial({
      name: 'shapewright-sky', vertexShader: SKY_VERTEX, fragmentShader: SKY_FRAGMENT, uniforms: this.u,
      depthTest: false, depthWrite: false, fog: false, lights: false,
    });
    const g = new THREE.BufferGeometry();
    g.setAttribute('position', new THREE.BufferAttribute(new Float32Array([-1, -1, 0, 3, -1, 0, -1, 3, 0]), 3));
    this.mesh = new THREE.Mesh(g, this.material);
    this.mesh.frustumCulled = false;
    this.mesh.renderOrder = -1000;
    this.mesh.matrixAutoUpdate = false;
    this.mesh.raycast = () => { /* the backdrop is never picked */ };
    this.mesh.visible = false;
    this.apply();
  }

  get current(): EnvSettings { return { ...this.settings }; }
  get visible(): boolean { return this.mesh.visible; }
  /** the floor is drawn (the grid fades a little over it) */
  get groundOn(): boolean { return this.mesh.visible && this.u.uGround.value > 0.5; }

  set(s: EnvSettings): void { this.settings = { ...s }; this.apply(); }

  /** the theme's flat background colour (None and Studio follow it) */
  setBackground(hex: number): void { this.bg = hex; this.apply(); }

  /** clouds are drifting: the view asks for frames at a low rate while this is true */
  get animating(): boolean {
    return this.mesh.visible && this.settings.animate && presetInfo(this.settings.preset).clouds;
  }

  /** world bounds of the content (min inclusive, max exclusive); the ground sits under them */
  setContent(min: readonly number[], max: readonly number[]): void {
    const ex = Math.max(1, max[0] - min[0]), ez = Math.max(1, max[2] - min[2]), ey = Math.max(1, max[1] - min[1]);
    const ext = Math.max(ex, ey, ez);
    this.u.uFloorY.value = min[1];
    (this.u.uCenter.value as THREE.Vector2).set((min[0] + max[0]) / 2, (min[2] + max[2]) / 2);
    (this.u.uHalf.value as THREE.Vector2).set(ex / 2, ez / 2);
    const radius = Math.max(48, ext * 6 + 24);
    this.u.uRadius.value = radius;
    this.applyFog();
  }

  private fogScale = 1;
  private applyFog(): void { this.u.uFog.value = (1.6 / (this.u.uRadius.value as number)) * this.fogScale; }

  private apply(): void {
    const look = skyLook(this.settings, this.bg);
    const u = this.u;
    (u.uZenith.value as THREE.Vector3).set(...hexToRgb(look.zenith));
    (u.uHorizon.value as THREE.Vector3).set(...hexToRgb(look.horizon));
    (u.uNadir.value as THREE.Vector3).set(...hexToRgb(look.nadir));
    u.uScreen.value = look.screen;
    u.uVignette.value = look.vignette;
    (u.uSunDir.value as THREE.Vector3).set(...look.sunDir);
    (u.uSunCol.value as THREE.Vector3).set(...hexToRgb(look.sunColor));
    u.uSunCos.value = Math.cos(THREE.MathUtils.degToRad(look.sunSize));
    u.uGlow.value = look.sunSize > 0 ? look.glow : 0;
    u.uClouds.value = look.clouds;
    (u.uCloudCol.value as THREE.Vector3).set(...hexToRgb(look.cloudColor));
    u.uStars.value = look.stars;
    u.uStarsLow.value = this.settings.preset === 'space' ? 1 : 0;
    u.uGround.value = look.ground ? 1 : 0;
    (u.uGroundCol.value as THREE.Vector3).set(...hexToRgb(look.groundColor));
    this.fogScale = look.fog / 0.012;
    this.applyFog();
    this.mesh.visible = look.visible && !this.failed;
  }

  /** Per drawn frame: camera basis and (when animating) the cloud clock. */
  update(camera: THREE.PerspectiveCamera): void {
    if (!this.mesh.visible) { this.lastT = 0; return; }
    const now = typeof performance !== 'undefined' ? performance.now() : Date.now();
    if (this.animating) {
      const dt = this.lastT ? Math.min(0.1, (now - this.lastT) / 1000) : 0;
      this.u.uTime.value = ((this.u.uTime.value as number) + dt) % 10000;
      this.lastT = now;
    } else this.lastT = 0;
    camera.updateMatrixWorld();
    const e = camera.matrixWorld.elements;
    const th = Math.tan(THREE.MathUtils.degToRad(camera.fov) / 2) / (camera.zoom || 1);
    (this.u.uRight.value as THREE.Vector3).set(e[0], e[1], e[2]).normalize().multiplyScalar(th * camera.aspect);
    (this.u.uUp.value as THREE.Vector3).set(e[4], e[5], e[6]).normalize().multiplyScalar(th);
    (this.u.uFwd.value as THREE.Vector3).set(-e[8], -e[9], -e[10]).normalize();
    this.u.uSkyK.value = Math.max(1, Math.tan(SKY_MIN_HALF_FOV) / th);
    (this.u.uCam.value as THREE.Vector3).copy(camera.getWorldPosition(this.tmp));
  }

  /**
   * After the first frame that used the sky program: if the GPU refused to compile or link it, hide the backdrop for
   * good (flat colour) and say so once. Returns true when it just failed (the caller redraws).
   */
  checkProgram(renderer: THREE.WebGLRenderer): boolean {
    if (this.checked || !this.mesh.visible) return false;
    const props = renderer.properties.get(this.material) as { currentProgram?: { diagnostics?: { runnable: boolean; programLog?: string } } };
    const prog = props.currentProgram;
    if (!prog) return false;
    this.checked = true;
    if (prog.diagnostics && !prog.diagnostics.runnable) {
      this.failed = true;
      this.mesh.visible = false;
      console.warn('Shapewright: the environment shader did not compile; using the flat background.', prog.diagnostics.programLog ?? '');
      return true;
    }
    return false;
  }

  dispose(): void {
    this.mesh.geometry.dispose();
    this.material.dispose();
  }
}
