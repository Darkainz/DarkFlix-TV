/**
 * The hero stage: four devices on a dark floor, lit by the eclipse ring of the DarkFlix mark.
 * Frames are drawn only while the stage is on screen and something is moving.
 */
import {
  ACESFilmicToneMapping,
  AdditiveBlending,
  AmbientLight,
  CanvasTexture,
  DirectionalLight,
  Group,
  Mesh,
  MeshBasicMaterial,
  PerspectiveCamera,
  PMREMGenerator,
  PointLight,
  Scene,
  SRGBColorSpace,
  Sprite,
  SpriteMaterial,
  TextureLoader,
  TorusGeometry,
  Vector3,
  WebGLRenderer,
  type Material,
  type Texture,
} from 'three';
import { RoomEnvironment } from 'three/examples/jsm/environments/RoomEnvironment.js';
import type { Tier } from '../lib/capability';
import { buildDevice, type DeviceName } from './devices';

const EMBER = 0xff6b3d;
const FLOOR = -1.15;

const PLACES: Record<DeviceName, { x: number; z: number; turn: number }> = {
  tv: { x: 0, z: -0.55, turn: 0 },
  windows: { x: 1.55, z: 0.25, turn: -0.36 },
  tablet: { x: -1.38, z: 0.5, turn: 0.34 },
  phone: { x: -0.36, z: 0.85, turn: 0.1 },
};

/** Where the camera looks, and how wide and tall a box it must keep in view. */
const VIEWS: Record<string, { target: [number, number, number]; width: number; height: number }> = {
  all: { target: [0, -0.02, 0], width: 4.45, height: 2.6 },
  tv: { target: [0, 0.02, -0.55], width: 3.7, height: 2.35 },
  windows: { target: [1.55, -0.3, 0.25], width: 2.35, height: 1.9 },
  tablet: { target: [-1.38, -0.68, 0.5], width: 1.75, height: 1.3 },
  phone: { target: [-0.36, -0.57, 0.85], width: 1.1, height: 1.4 },
};

export interface Stage {
  focus(view: string): void;
  dispose(): void;
}

function glowTexture(): CanvasTexture {
  const canvas = document.createElement('canvas');
  canvas.width = canvas.height = 256;
  const context = canvas.getContext('2d')!;
  const gradient = context.createRadialGradient(128, 128, 0, 128, 128, 128);
  gradient.addColorStop(0, 'rgba(255,107,61,0.42)');
  gradient.addColorStop(0.45, 'rgba(255,107,61,0.14)');
  gradient.addColorStop(1, 'rgba(255,107,61,0)');
  context.fillStyle = gradient;
  context.fillRect(0, 0, 256, 256);
  return new CanvasTexture(canvas);
}

/** A faded mirror copy under the floor stands in for a reflection: no second render pass. */
function reflectionOf(device: Group): Group {
  const copy = device.clone(true);
  copy.traverse((node) => {
    if (node instanceof Mesh) {
      const material = (node.material as Material).clone();
      material.transparent = true;
      material.opacity = 0.1;
      material.depthWrite = false;
      node.material = material;
    }
  });
  copy.scale.y = -1;
  copy.position.y = 2 * FLOOR - device.position.y;
  return copy;
}

export async function createScene(
  canvas: HTMLCanvasElement,
  textureUrls: Record<string, string>,
  tier: Exclude<Tier, 'off'>,
  onLost: () => void,
): Promise<Stage> {
  const full = tier === 'full';
  const still = tier === 'still';
  const loader = new TextureLoader();
  const names = Object.keys(PLACES) as DeviceName[];
  // Loaded before the renderer: a missing capture leaves the still picture, not a black device.
  const pictures = new Map<DeviceName, Texture>(
    await Promise.all(
      names.map(async (name) => {
        const texture = await loader.loadAsync(textureUrls[name]!);
        texture.colorSpace = SRGBColorSpace;
        return [name, texture] as const;
      }),
    ),
  );

  const renderer = new WebGLRenderer({ canvas, alpha: true, antialias: true, powerPreference: 'low-power' });
  renderer.setPixelRatio(Math.min(window.devicePixelRatio, full ? 2 : 1.5));
  renderer.toneMapping = ACESFilmicToneMapping;
  for (const texture of pictures.values()) texture.anisotropy = Math.min(8, renderer.capabilities.getMaxAnisotropy());

  const scene = new Scene();
  const environment = new PMREMGenerator(renderer);
  const room = new RoomEnvironment();
  scene.environment = environment.fromScene(room, 0.04).texture;
  scene.environmentIntensity = 0.35;
  room.dispose();
  environment.dispose();

  const camera = new PerspectiveCamera(26, 1, 0.1, 60);
  const world = new Group();
  scene.add(world);

  scene.add(new AmbientLight(0xfff1e6, 0.25));
  const key = new DirectionalLight(0xfff3e8, 1.4);
  key.position.set(-2.5, 3, 4);
  const rim = new PointLight(EMBER, 9, 8, 1.6);
  rim.position.set(0.3, 0.6, -1.4);
  scene.add(key, rim);

  const ring = new Mesh(new TorusGeometry(1.62, 0.016, 12, 160), new MeshBasicMaterial({ color: EMBER, toneMapped: false }));
  ring.position.set(0, 0.08, -1.35);
  const glow = new Sprite(
    new SpriteMaterial({ map: glowTexture(), transparent: true, depthWrite: false, blending: AdditiveBlending }),
  );
  glow.scale.set(4.7, 3.5, 1);
  glow.position.set(0, 0.1, -1.5);
  world.add(ring, glow);

  const devices = names.map((name) => {
    const device = buildDevice(name, pictures.get(name)!);
    const place = PLACES[name];
    device.position.set(place.x, FLOOR, place.z);
    device.rotation.y = place.turn;
    world.add(device);
    if (full) world.add(reflectionOf(device));
    return device;
  });

  const look = new Vector3(...VIEWS['all']!.target);
  const wantedLook = look.clone();
  let view = VIEWS['all']!;
  let distance = 0;
  let pointerX = 0;
  let pointerY = 0;
  let drag = 0;
  let scroll = 0;
  let frame = 0;
  let visible = true;
  let started = performance.now();

  const wantedDistance = () => {
    const tangent = Math.tan((camera.fov * Math.PI) / 360);
    return Math.max(view.height / 2 / tangent, view.width / 2 / (tangent * camera.aspect)) + 1;
  };

  function draw(time: number) {
    frame = 0;
    const ease = still ? 1 : 0.085;
    const wanted = wantedDistance();
    distance += (wanted - distance) * ease;
    look.lerp(wantedLook, ease);
    const turn = drag + pointerX * 0.11 - scroll * 0.3;
    const tilt = pointerY * 0.05;
    world.rotation.y += (turn - world.rotation.y) * ease;
    world.rotation.x += (tilt - world.rotation.x) * ease;

    // The only motion nobody asked for, and only on capable machines: a slow breath of the light.
    if (full) {
      const breath = Math.sin((time - started) / 1900);
      rim.intensity = 9 + breath * 1.2;
      (glow.material as SpriteMaterial).opacity = 0.92 + breath * 0.08;
      devices[3]!.position.y = FLOOR + 0.02 + breath * 0.012;
    }
    // Scrolling away, the devices drift apart in depth.
    for (const [index, device] of devices.entries()) {
      device.position.z = PLACES[names[index]!].z + (index === 0 ? -0.35 : 0.3) * scroll;
    }

    camera.position.set(look.x, look.y + distance * 0.1, look.z + distance);
    camera.lookAt(look);
    renderer.render(scene, camera);

    const moving =
      Math.abs(wanted - distance) > 0.004 ||
      look.distanceTo(wantedLook) > 0.002 ||
      Math.abs(turn - world.rotation.y) > 0.001 ||
      Math.abs(tilt - world.rotation.x) > 0.001;
    if (moving || full) request();
  }

  function request() {
    if (!frame && visible && !document.hidden) frame = requestAnimationFrame(draw);
  }

  function resize() {
    const { clientWidth: width, clientHeight: height } = canvas;
    if (!width || !height) return;
    renderer.setSize(width, height, false);
    camera.aspect = width / height;
    camera.updateProjectionMatrix();
    if (!distance) distance = wantedDistance() * (still ? 1 : 1.18);
    request();
  }

  const listeners = new AbortController();
  const options = { signal: listeners.signal, passive: true } as const;
  let dragFrom: number | null = null;

  if (!still) {
    if (full) {
      window.addEventListener(
        'pointermove',
        (event) => {
          if (event.pointerType !== 'mouse') return;
          pointerX = (event.clientX / window.innerWidth) * 2 - 1;
          pointerY = (event.clientY / window.innerHeight) * 2 - 1;
          request();
        },
        options,
      );
    }
    canvas.addEventListener('pointerdown', (event) => {
      dragFrom = event.clientX - drag * 420;
      canvas.setPointerCapture(event.pointerId);
    }, options);
    canvas.addEventListener('pointermove', (event) => {
      if (dragFrom === null) return;
      drag = Math.max(-0.6, Math.min(0.6, (event.clientX - dragFrom) / 420));
      request();
    }, options);
    for (const type of ['pointerup', 'pointercancel'] as const) {
      canvas.addEventListener(type, () => (dragFrom = null), options);
    }
    window.addEventListener(
      'scroll',
      () => {
        scroll = Math.max(0, Math.min(1, window.scrollY / Math.max(1, canvas.clientHeight * 1.4)));
        request();
      },
      options,
    );
  }

  const observer = new IntersectionObserver(([entry]) => {
    visible = entry!.isIntersecting;
    if (visible) request();
  });
  observer.observe(canvas);
  const sizes = new ResizeObserver(resize);
  sizes.observe(canvas);
  document.addEventListener('visibilitychange', request, options);
  canvas.addEventListener('webglcontextlost', (event) => {
    event.preventDefault();
    dispose();
    onLost();
  }, { signal: listeners.signal });

  function dispose() {
    cancelAnimationFrame(frame);
    visible = false;
    listeners.abort();
    observer.disconnect();
    sizes.disconnect();
    renderer.dispose();
  }

  resize();
  started = performance.now();

  return {
    focus(name) {
      view = VIEWS[name] ?? VIEWS['all']!;
      wantedLook.set(...view.target);
      drag = 0;
      request();
    },
    dispose,
  };
}
