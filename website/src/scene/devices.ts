/** The four devices, built from a few extruded shapes: no model files to download. */
import {
  CylinderGeometry,
  ExtrudeGeometry,
  Group,
  Mesh,
  MeshBasicMaterial,
  MeshStandardMaterial,
  PlaneGeometry,
  Shape,
  type Texture,
} from 'three';

export type DeviceName = 'tv' | 'windows' | 'tablet' | 'phone';

interface Frame {
  /** Size of the picture. */
  width: number;
  height: number;
  bezel: number;
  depth: number;
  radius: number;
}

export const FRAMES: Record<DeviceName, Frame> = {
  tv: { width: 3.2, height: 1.8, bezel: 0.035, depth: 0.08, radius: 0.04 },
  windows: { width: 1.76, height: 1.1, bezel: 0.04, depth: 0.05, radius: 0.04 },
  tablet: { width: 1.28, height: 0.8, bezel: 0.055, depth: 0.04, radius: 0.08 },
  phone: { width: 0.5, height: 1.083, bezel: 0.028, depth: 0.045, radius: 0.08 },
};

function roundedRect(width: number, height: number, radius: number): Shape {
  const [x, y] = [-width / 2, -height / 2];
  const shape = new Shape();
  shape.moveTo(x + radius, y);
  shape.lineTo(x + width - radius, y);
  shape.quadraticCurveTo(x + width, y, x + width, y + radius);
  shape.lineTo(x + width, y + height - radius);
  shape.quadraticCurveTo(x + width, y + height, x + width - radius, y + height);
  shape.lineTo(x + radius, y + height);
  shape.quadraticCurveTo(x, y + height, x, y + height - radius);
  shape.lineTo(x, y + radius);
  shape.quadraticCurveTo(x, y, x + radius, y);
  return shape;
}

function slab(width: number, height: number, depth: number, radius: number, material: MeshStandardMaterial): Mesh {
  const geometry = new ExtrudeGeometry(roundedRect(width, height, radius), {
    depth,
    bevelEnabled: true,
    bevelThickness: 0.008,
    bevelSize: 0.008,
    bevelSegments: 2,
    curveSegments: 8,
  });
  geometry.translate(0, 0, -depth);
  return new Mesh(geometry, material);
}

/** The group's origin is where the device rests, in the middle of its foot. */
export function buildDevice(name: DeviceName, picture: Texture): Group {
  const frame = FRAMES[name];
  const shell = new MeshStandardMaterial({ color: 0x17151d, metalness: 0.75, roughness: 0.34 });
  const metal = new MeshStandardMaterial({ color: 0x3a3642, metalness: 0.85, roughness: 0.3 });
  const width = frame.width + frame.bezel * 2;
  const height = frame.height + frame.bezel * 2;

  const panel = new Group();
  panel.add(slab(width, height, frame.depth, frame.radius, shell));
  // Unlit: the capture keeps its own colours whatever the lights do.
  const screen = new Mesh(new PlaneGeometry(frame.width, frame.height), new MeshBasicMaterial({ map: picture, toneMapped: false }));
  screen.position.z = 0.012;
  panel.add(screen);

  const device = new Group();
  device.name = name;
  let lift = height / 2;

  if (name === 'tv') {
    lift += 0.14;
    for (const side of [-1, 1]) {
      const leg = new Mesh(new CylinderGeometry(0.022, 0.03, 0.18, 12), metal);
      leg.position.set(side * width * 0.32, 0.07, -frame.depth / 2);
      leg.rotation.z = side * -0.45;
      device.add(leg);
    }
  } else if (name === 'windows') {
    lift += 0.26;
    const neck = slab(0.16, 0.36, 0.035, 0.02, metal);
    neck.position.set(0, 0.18, -frame.depth);
    const base = new Mesh(new CylinderGeometry(0.34, 0.36, 0.025, 40), metal);
    base.position.set(0, 0.012, -frame.depth);
    base.scale.z = 0.6;
    device.add(neck, base);
  }
  panel.position.y = lift;
  device.add(panel);
  return device;
}
