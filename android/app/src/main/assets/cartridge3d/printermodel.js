// Industrial darkroom thermal receipt printer, modelled in millimetres with Three.js PBR,
// in the same physical-craft tradition as cartmodel.js.
//
// Everything is built from true 3D parts: sculpted beveled two-tone aluminum chassis with
// parting-line seam, hinged top roll dome, recessed exit chute, rotating matte rubber platen
// roller, extruded brushed-steel sawtooth tear blade, side knurled aluminum feed wheel,
// cover-release latch & cooling louvers, tactile 3D FEED/CUT keycaps, dual translucent LEDs,
// rubber feet, and a 3D curved thermal paper ribbon rising upward out of the chute.
window.ThermalPrinterModel = function (THREE, renderer) {
  'use strict';

  function rand(n) {
    const x = Math.sin(n * 127.1 + 311.7) * 43758.5453;
    return x - Math.floor(x);
  }

  function canvasTexture(w, h, draw, srgb, nearest) {
    const c = document.createElement('canvas');
    c.width = w;
    c.height = h;
    const g = c.getContext('2d');
    draw(g, w, h);
    const t = new THREE.CanvasTexture(c);
    if (nearest) {
      t.magFilter = THREE.NearestFilter;
      t.minFilter = THREE.LinearFilter;
      t.generateMipmaps = false;
    } else {
      t.anisotropy = Math.min(8, renderer.capabilities.getMaxAnisotropy());
    }
    if (srgb) t.colorSpace = THREE.SRGBColorSpace;
    return t;
  }

  // ------------------------------------------------------------------ procedural PBR textures
  // Fine bead-blasted anodized metal roughness
  const anodizedRough = canvasTexture(512, 512, (g, w, h) => {
    const img = g.createImageData(w, h);
    const d = img.data;
    for (let i = 0; i < w * h; i++) {
      const n = 112 + Math.floor((rand(i * 1.13) - 0.5) * 28);
      const o = i * 4;
      d[o] = d[o + 1] = d[o + 2] = n;
      d[o + 3] = 255;
    }
    g.putImageData(img, 0, 0);
  }, false, false);
  anodizedRough.wrapS = anodizedRough.wrapT = THREE.RepeatWrapping;
  anodizedRough.repeat.set(2, 2);

  // Horizontal brushed aluminum roughness (for tear blade, faceplate & side knob)
  const brushedRough = canvasTexture(512, 256, (g, w, h) => {
    for (let y = 0; y < h; y++) {
      const v = 74 + Math.floor(42 * rand(y * 3.7));
      g.fillStyle = 'rgb(' + v + ',' + v + ',' + v + ')';
      g.fillRect(0, y, w, 1);
    }
  }, false, false);
  brushedRough.wrapS = brushedRough.wrapT = THREE.RepeatWrapping;

  // Front engraved fascia badge texture (clean neutral brushed graphite aluminum)
  const fasciaTex = canvasTexture(1024, 256, (g, w, h) => {
    const gr = g.createLinearGradient(0, 0, 0, h);
    gr.addColorStop(0, '#2a2a2d');
    gr.addColorStop(0.5, '#202023');
    gr.addColorStop(1, '#18181b');
    g.fillStyle = gr;
    g.fillRect(0, 0, w, h);

    // Fine brushed hairline lines
    g.fillStyle = 'rgba(255,255,255,0.025)';
    for (let y = 0; y < h; y += 3) {
      if (rand(y) > 0.4) g.fillRect(0, y, w, 1);
    }

    // Subtle top specular hairline
    g.fillStyle = 'rgba(255,255,255,0.12)';
    g.fillRect(0, 0, w, 2);

    // Left machined logo & model engraving
    g.fillStyle = '#e8e6e1';
    g.font = '700 42px "Roboto", "Helvetica Neue", sans-serif';
    g.textAlign = 'left';
    g.textBaseline = 'middle';
    g.fillText('PHOTO ALL', 48, 92);

    // Thin precision accent rule
    g.fillStyle = '#c84b31';
    g.fillRect(48, 126, 44, 5);
    g.fillStyle = 'rgba(232,230,225,0.22)';
    g.fillRect(100, 128, 224, 2);

    g.fillStyle = 'rgba(232,230,225,0.68)';
    g.font = '600 22px monospace';
    g.fillText('THERMAL LAB-01  ·  203 DPI', 48, 174);

    // Right LED labels (aligned cleanly under LED domes)
    g.textAlign = 'center';
    g.font = '700 19px monospace';
    g.fillStyle = 'rgba(232,230,225,0.64)';
    g.fillText('PWR', 882, 184);
    g.fillText('ACT', 948, 184);
  }, true, false);

  function keycapTexture(label) {
    return canvasTexture(256, 128, (g, w, h) => {
      g.fillStyle = '#252528';
      g.fillRect(0, 0, w, h);
      g.strokeStyle = 'rgba(255,255,255,0.14)';
      g.lineWidth = 4;
      g.strokeRect(4, 4, w - 8, h - 8);
      g.fillStyle = '#dcd9d2';
      g.font = '700 42px monospace';
      g.textAlign = 'center';
      g.textBaseline = 'middle';
      g.fillText(label, w / 2, h / 2 + 2);
    }, true, false);
  }

  function ledGlowTexture(hexColor) {
    return canvasTexture(128, 128, (g, w, h) => {
      const gr = g.createRadialGradient(w / 2, h / 2, 2, w / 2, h / 2, w / 2);
      gr.addColorStop(0, hexColor);
      gr.addColorStop(0.28, hexColor + 'aa');
      gr.addColorStop(0.65, hexColor + '28');
      gr.addColorStop(1, hexColor + '00');
      g.fillStyle = gr;
      g.fillRect(0, 0, w, h);
    }, true, false);
  }

  // ------------------------------------------------------------------ PBR materials
  const bodyLowerMat = new THREE.MeshPhysicalMaterial({
    color: 0x262629,
    metalness: 0.34,
    roughness: 0.56,
    roughnessMap: anodizedRough,
    clearcoat: 0.08,
    clearcoatRoughness: 0.45,
    envMapIntensity: 1.15,
  });

  const bodyUpperMat = new THREE.MeshPhysicalMaterial({
    color: 0x343439,
    metalness: 0.44,
    roughness: 0.45,
    roughnessMap: anodizedRough,
    clearcoat: 0.12,
    clearcoatRoughness: 0.38,
    envMapIntensity: 1.22,
  });

  const steelMat = new THREE.MeshPhysicalMaterial({
    color: 0xe0ded8,
    metalness: 0.94,
    roughness: 0.28,
    roughnessMap: brushedRough,
    envMapIntensity: 1.65,
    side: THREE.DoubleSide,
  });

  const darkSteelMat = new THREE.MeshPhysicalMaterial({
    color: 0x3b3b40,
    metalness: 0.86,
    roughness: 0.38,
    roughnessMap: brushedRough,
    envMapIntensity: 1.25,
  });

  const cavityMat = new THREE.MeshStandardMaterial({
    color: 0x0b0b0c,
    roughness: 0.92,
    metalness: 0.1,
  });

  const rubberMat = new THREE.MeshStandardMaterial({
    color: 0x161618,
    roughness: 0.88,
    metalness: 0.02,
  });

  const fasciaMat = new THREE.MeshPhysicalMaterial({
    map: fasciaTex,
    roughness: 0.42,
    roughnessMap: brushedRough,
    metalness: 0.42,
    clearcoat: 0.15,
    clearcoatRoughness: 0.32,
    envMapIntensity: 1.1,
  });

  // ------------------------------------------------------------------ dimensions (mm)
  const W = 126;          // total width
  const BODY_W = 120;     // extruded core width before 2.5mm bevels
  const CHUTE_W = 80;     // top paper slot width
  const CHUTE_Z = 14;     // z position of paper exit slot
  const CHUTE_Y = 48.2;   // y height of top deck at chute

  const root = new THREE.Group();
  const chassis = new THREE.Group();
  root.add(chassis);

  // ------------------------------------------------------------------ 1. Four molded rubber feet
  const footGeo = new THREE.CylinderGeometry(6.2, 6.8, 3.2, 32);
  for (const fx of [-47, 47]) {
    for (const fz of [-31, 31]) {
      const foot = new THREE.Mesh(footGeo, rubberMat);
      foot.position.set(fx, 1.6, fz);
      foot.castShadow = true;
      foot.receiveShadow = true;
      chassis.add(foot);
    }
  }

  // ------------------------------------------------------------------ 2. Sculpted lower chassis (ExtrudeGeometry)
  // Profile in (z, y) rotated -90° around Y so local +X -> -Z, local +Y -> +Y, extrusion along +X!
  // Let's keep it super clean: draw profile in (x = -z, y = y), extrude along Z, then rotateY(Math.PI / 2):
  // After rotateY(Math.PI / 2): local (px, py, pz) -> world (pz, py, -px)
  // So px = -worldZ  <=>  worldZ = -px!
  function buildExtrudedProfile(pts, width, bevel, mat) {
    const shape = new THREE.Shape();
    shape.moveTo(pts[0][0], pts[0][1]);
    for (let i = 1; i < pts.length; i++) {
      const p = pts[i];
      if (p.length === 4) shape.quadraticCurveTo(p[0], p[1], p[2], p[3]);
      else shape.lineTo(p[0], p[1]);
    }
    shape.closePath();
    const geo = new THREE.ExtrudeGeometry(shape, {
      depth: width,
      bevelEnabled: true,
      bevelThickness: bevel,
      bevelSize: bevel,
      bevelSegments: 5,
      curveSegments: 24,
    });
    geo.translate(0, 0, -width / 2);
    geo.rotateY(Math.PI / 2); // now worldX = extrude depth, worldY = py, worldZ = -px
    geo.computeVertexNormals();
    const mesh = new THREE.Mesh(geo, mat);
    mesh.castShadow = true;
    mesh.receiveShadow = true;
    return mesh;
  }

  // Lower main structural tub: worldZ from -42 (back) to +42 (front), y from 3.2 to 32
  // Remember px = -worldZ: back is +42, front is -42
  const lowerPts = [
    [-38, 3.4],             // front bottom chamfer
    [38, 3.4],              // rear bottom
    [43, 6.0, 43, 12.0],    // rear bottom corner curve
    [43, 30.0],             // rear mid wall
    [-42.5, 30.0],          // front parting line
    [-43.2, 13.0],          // front slight taper
    [-43.0, 5.5, -38, 3.4], // front lower bevel
  ];
  chassis.add(buildExtrudedProfile(lowerPts, BODY_W, 2.4, bodyLowerMat));

  // Recessed dark parting-line trim band between lower chassis & upper cover
  const seamBand = new THREE.Mesh(new THREE.BoxGeometry(BODY_W + 3.2, 2.2, 85.4), cavityMat);
  seamBand.position.set(0, 31.2, 0.2);
  chassis.add(seamBand);

  // Upper sculpted hinged paper-roll cover (rear dome behind chute + sloped front brow in front of chute)
  // Rear dome: worldZ from -42 to +7.5 (px from +42 down to -7.5), smoothly arched over the thermal paper roll!
  const rearLidPts = [
    [-7.0, 32.0],
    [42.2, 32.0],
    [42.2, 46.5],
    [41.5, 53.5, 31.0, 55.2], // rounded back shoulder
    [6.0, 56.4],              // subtle roll dome crown
    [-6.8, 52.8, -7.2, 47.6], // smooth chamfer down into rear lip of paper chute
    [-7.2, 32.0],
  ];
  chassis.add(buildExtrudedProfile(rearLidPts, BODY_W - 0.6, 2.2, bodyUpperMat));

  // Front top brow & sloped control deck: worldZ from +21.5 to +43.0 (px from -21.5 to -43.0)
  const frontDeckPts = [
    [-42.2, 32.0],
    [-21.2, 32.0],
    [-21.2, 46.2],
    [-22.2, 47.4, -26.0, 46.6], // front chute lip shoulder
    [-39.2, 43.2],              // gentle forward slope
    [-42.4, 42.0, -42.4, 37.5], // front top edge chamfer
    [-42.2, 32.0],
  ];
  chassis.add(buildExtrudedProfile(frontDeckPts, BODY_W - 0.6, 2.0, bodyUpperMat));

  // Side cheek bridges connecting rear dome and front deck on left & right of the paper chute
  const cheekPts = [
    [-24.0, 32.0],
    [-5.0, 32.0],
    [-5.0, 49.0],
    [-24.0, 46.2],
  ];
  for (const side of [-1, 1]) {
    const cheek = buildExtrudedProfile(cheekPts, 17.5, 1.8, bodyUpperMat);
    cheek.position.x = side * 51.2;
    chassis.add(cheek);
  }

  // ------------------------------------------------------------------ 3. Recessed paper exit chute & rotating platen roller
  // Dark recessed throat box sitting between rear dome (z=+7.2) and front brow (z=+21.2)
  const chuteCavity = new THREE.Mesh(new THREE.BoxGeometry(CHUTE_W + 4.5, 16, 13.5), cavityMat);
  chuteCavity.position.set(0, 40.5, CHUTE_Z);
  chassis.add(chuteCavity);

  // Machined dark-steel collar framing the paper slot
  const collarBack = new THREE.Mesh(new THREE.BoxGeometry(CHUTE_W + 7, 2.0, 2.2), darkSteelMat);
  collarBack.position.set(0, 48.2, CHUTE_Z - 6.8);
  chassis.add(collarBack);
  const collarFront = new THREE.Mesh(new THREE.BoxGeometry(CHUTE_W + 7, 2.0, 2.0), darkSteelMat);
  collarFront.position.set(0, 47.2, CHUTE_Z + 6.4);
  chassis.add(collarFront);
  for (const s of [-1, 1]) {
    const collarSide = new THREE.Mesh(new THREE.BoxGeometry(2.4, 2.2, 15.0), darkSteelMat);
    collarSide.position.set(s * (CHUTE_W / 2 + 2.3), 47.7, CHUTE_Z);
    chassis.add(collarSide);
  }

  // Rotating matte black rubber platen roller visible inside the chute!
  const platenGroup = new THREE.Group();
  platenGroup.position.set(0, 43.2, CHUTE_Z - 2.6);
  const platenRoller = new THREE.Mesh(new THREE.CylinderGeometry(4.4, 4.4, CHUTE_W + 1.5, 36), rubberMat);
  platenRoller.rotation.z = Math.PI / 2;
  platenGroup.add(platenRoller);
  // Subtle axial rubber grip ribs so roller spin is subtly visible
  for (let i = 0; i < 6; i++) {
    const a = (i / 6) * Math.PI * 2;
    const rib = new THREE.Mesh(new THREE.BoxGeometry(CHUTE_W + 1.2, 0.45, 0.45), darkSteelMat);
    rib.position.set(0, Math.cos(a) * 4.35, Math.sin(a) * 4.35);
    platenGroup.add(rib);
  }
  chassis.add(platenGroup);

  // Warm thermal head inner glow strip (only visible during active printing)
  const headGlowMat = new THREE.MeshBasicMaterial({
    color: 0xff6b2b,
    transparent: true,
    opacity: 0.0,
    blending: THREE.AdditiveBlending,
    depthWrite: false,
  });
  const headGlow = new THREE.Mesh(new THREE.PlaneGeometry(CHUTE_W - 4, 4.5), headGlowMat);
  headGlow.rotation.x = -Math.PI / 2;
  headGlow.position.set(0, 46.8, CHUTE_Z + 0.5);
  chassis.add(headGlow);

  // ------------------------------------------------------------------ 4. Extruded brushed-steel sawtooth tear blade
  const bladeGroup = new THREE.Group();
  const teeth = 26;
  const bladeW = CHUTE_W + 1.0;
  const toothW = bladeW / teeth;
  const bladeShape = new THREE.Shape();
  bladeShape.moveTo(-bladeW / 2, 0);
  bladeShape.lineTo(bladeW / 2, 0);
  bladeShape.lineTo(bladeW / 2, 2.2);
  for (let i = teeth - 1; i >= 0; i--) {
    const xRight = -bladeW / 2 + (i + 1) * toothW;
    const xMid = -bladeW / 2 + (i + 0.5) * toothW;
    const xLeft = -bladeW / 2 + i * toothW;
    bladeShape.lineTo(xRight, 2.2);
    bladeShape.lineTo(xMid, 4.25);
    bladeShape.lineTo(xLeft, 2.2);
  }
  bladeShape.closePath();

  const bladeGeo = new THREE.ExtrudeGeometry(bladeShape, {
    depth: 0.75,
    bevelEnabled: true,
    bevelThickness: 0.14,
    bevelSize: 0.12,
    bevelSegments: 2,
  });
  bladeGeo.translate(0, 0, -0.375);
  bladeGeo.computeVertexNormals();
  const bladeMesh = new THREE.Mesh(bladeGeo, steelMat);
  bladeMesh.castShadow = true;
  bladeMesh.receiveShadow = true;
  bladeGroup.add(bladeMesh);
  bladeGroup.position.set(0, 46.6, CHUTE_Z + 5.2);
  bladeGroup.rotation.x = -0.22; // angled cleanly toward emerging paper
  chassis.add(bladeGroup);

  // ------------------------------------------------------------------ 5. Front engraved faceplate + 3D tactile keys + LEDs
  const fasciaPanel = new THREE.Mesh(new THREE.BoxGeometry(108, 21.0, 1.4), fasciaMat);
  fasciaPanel.position.set(0, 19.2, 45.75);
  fasciaPanel.castShadow = true;
  fasciaPanel.receiveShadow = true;
  chassis.add(fasciaPanel);

  // Machined bezel frame around fascia
  const fasciaFrame = new THREE.Mesh(new THREE.BoxGeometry(110.6, 23.0, 1.2), cavityMat);
  fasciaFrame.position.set(0, 19.2, 45.25);
  chassis.add(fasciaFrame);

  // Two physical 3D beveled keycaps (FEED & CUT)
  function buildKeycap(xPos, label) {
    const g = new THREE.Group();
    const bezel = new THREE.Mesh(new THREE.BoxGeometry(16.5, 9.6, 1.2), cavityMat);
    g.add(bezel);
    const capGeo = new THREE.BoxGeometry(14.6, 7.8, 2.8);
    const capFaceMat = new THREE.MeshPhysicalMaterial({
      map: keycapTexture(label),
      roughness: 0.42,
      metalness: 0.25,
      clearcoat: 0.12,
    });
    const cap = new THREE.Mesh(capGeo, [
      darkSteelMat, darkSteelMat, darkSteelMat, darkSteelMat, capFaceMat, darkSteelMat,
    ]);
    cap.position.z = 1.2;
    cap.castShadow = true;
    g.add(cap);
    g.position.set(xPos, 19.6, 46.3);
    chassis.add(g);
    return cap;
  }
  const feedKey = buildKeycap(8.5, 'FEED');
  const cutKey = buildKeycap(27.0, 'CUT');

  // Dual translucent dome LEDs (PWR emerald-cyan + ACT amber/safe-red)
  function buildLed(xPos, colorHex) {
    const bezel = new THREE.Mesh(new THREE.CylinderGeometry(2.35, 2.55, 1.3, 24), steelMat);
    bezel.rotation.x = Math.PI / 2;
    bezel.position.set(xPos, 21.8, 46.4);
    chassis.add(bezel);

    const mat = new THREE.MeshPhysicalMaterial({
      color: colorHex,
      emissive: colorHex,
      emissiveIntensity: 1.4,
      roughness: 0.12,
      metalness: 0.0,
      clearcoat: 1.0,
    });
    const dome = new THREE.Mesh(new THREE.SphereGeometry(1.65, 20, 12, 0, Math.PI * 2, 0, Math.PI * 0.55), mat);
    dome.rotation.x = Math.PI / 2;
    dome.position.set(xPos, 21.8, 46.8);
    chassis.add(dome);

    const glowMat = new THREE.SpriteMaterial({
      map: ledGlowTexture('#' + colorHex.toString(16).padStart(6, '0')),
      transparent: true,
      opacity: 0.72,
      blending: THREE.AdditiveBlending,
      depthWrite: false,
    });
    const glow = new THREE.Sprite(glowMat);
    glow.position.set(xPos, 21.8, 48.2);
    glow.scale.set(11, 11, 1);
    chassis.add(glow);
    return { mat, glowMat };
  }
  const pwrLed = buildLed(40.6, 0x2de0b8);
  const actLed = buildLed(47.6, 0xe8a538);

  // ------------------------------------------------------------------ 6. Right-side knurled aluminum feed wheel
  const wheelGroup = new THREE.Group();
  wheelGroup.position.set(62.4, 38.0, CHUTE_Z - 2.6);
  (function buildKnurledWheel() {
    const r = 10.6;
    const depth = 6.2;
    const geo = new THREE.CylinderGeometry(r, r, depth, 140, 4, true);
    const pos = geo.attributes.position;
    for (let i = 0; i < pos.count; i++) {
      const x = pos.getX(i);
      const z = pos.getZ(i);
      const a = Math.atan2(z, x);
      const k = 1 + 0.042 * Math.max(0, Math.cos(a * 28));
      pos.setX(i, x * k);
      pos.setZ(i, z * k);
    }
    geo.computeVertexNormals();
    const barrel = new THREE.Mesh(geo, darkSteelMat);
    barrel.rotation.z = Math.PI / 2;
    barrel.castShadow = true;
    wheelGroup.add(barrel);

    // Outer turned satin steel end face + recessed axle screw
    const capFace = new THREE.Mesh(new THREE.CircleGeometry(r * 0.98, 48), steelMat);
    capFace.rotation.y = Math.PI / 2;
    capFace.position.x = depth / 2 + 0.05;
    wheelGroup.add(capFace);

    const innerRing = new THREE.Mesh(new THREE.RingGeometry(4.2, 5.2, 48), darkSteelMat);
    innerRing.rotation.y = Math.PI / 2;
    innerRing.position.x = depth / 2 + 0.12;
    wheelGroup.add(innerRing);

    const slot = new THREE.Mesh(new THREE.BoxGeometry(0.4, 1.3, 6.2), cavityMat);
    slot.position.x = depth / 2 + 0.14;
    wheelGroup.add(slot);

    // Mounting collar against chassis cheek
    const collar = new THREE.Mesh(new THREE.CylinderGeometry(11.6, 11.8, 1.6, 48), cavityMat);
    collar.rotation.z = Math.PI / 2;
    collar.position.x = -depth / 2 + 0.4;
    wheelGroup.add(collar);
  })();
  chassis.add(wheelGroup);

  // ------------------------------------------------------------------ 7. Left-side cover latch + cooling louvers
  const latchRecess = new THREE.Mesh(new THREE.BoxGeometry(1.6, 11.0, 14.0), cavityMat);
  latchRecess.position.set(-62.2, 39.0, 12.0);
  chassis.add(latchRecess);
  const latchTab = new THREE.Mesh(new THREE.BoxGeometry(2.2, 8.6, 11.4), steelMat);
  latchTab.position.set(-62.7, 39.0, 12.0);
  latchTab.castShadow = true;
  chassis.add(latchTab);

  for (let i = 0; i < 5; i++) {
    const louver = new THREE.Mesh(new THREE.BoxGeometry(1.4, 13.0, 2.0), cavityMat);
    louver.position.set(-62.2, 17.5, -24 + i * 5.2);
    chassis.add(louver);
  }

  // ------------------------------------------------------------------ 8. 3D Curved Thermal Paper Ribbon (bottom-up!)
  // Clipping plane hides paper cleanly inside the chute while attached; cleared once torn!
  const chuteClipPlane = new THREE.Plane(new THREE.Vector3(0, 1, 0), -(CHUTE_Y - 1.8));

  // Crisp sawtooth alpha mask generator (top edge ALWAYS serrated; bottom edge serrated once torn)
  function makePaperAlpha(tornBottom) {
    return canvasTexture(512, 512, (g, w, h) => {
      g.fillStyle = '#000';
      g.fillRect(0, 0, w, h);
      g.fillStyle = '#fff';
      const zigH = 11;
      const step = w / teeth;
      g.beginPath();
      g.moveTo(0, zigH);
      for (let i = 0; i < teeth; i++) {
        g.lineTo((i + 0.5) * step, 0);
        g.lineTo((i + 1) * step, zigH);
      }
      if (tornBottom) {
        g.lineTo(w, h - zigH);
        for (let i = teeth - 1; i >= 0; i--) {
          g.lineTo((i + 0.5) * step, h);
          g.lineTo(i * step, h - zigH);
        }
      } else {
        g.lineTo(w, h);
        g.lineTo(0, h);
      }
      g.closePath();
      g.fill();
    }, false, false);
  }

  const alphaAttached = makePaperAlpha(false);
  const alphaTorn = makePaperAlpha(true);

  const PAPER_SEG_X = 28;
  const PAPER_SEG_Y = 44;
  let paperW = 70;
  let paperH = 110;
  const paperGeo = new THREE.PlaneGeometry(paperW, paperH, PAPER_SEG_X, PAPER_SEG_Y);

  // Paper material: neutral pure matte thermal paper!
  // Slight balanced self-illumination (emissiveMap @ 0.22) prevents ACES shadows from muddying white paper
  // while preserving crisp 3D shading across the gentle forward curl!
  const paperMat = new THREE.MeshStandardMaterial({
    color: 0xffffff,
    roughness: 0.88,
    metalness: 0.0,
    side: THREE.DoubleSide,
    alphaMap: alphaAttached,
    alphaTest: 0.42,
    transparent: true,
    opacity: 1.0,
    envMapIntensity: 0.12,
    clippingPlanes: [chuteClipPlane],
    emissive: new THREE.Color(0xffffff),
    emissiveIntensity: 0.38,
  });

  const paperMesh = new THREE.Mesh(paperGeo, paperMat);
  paperMesh.castShadow = true;
  paperMesh.receiveShadow = false; // avoids shadow-acne rings on thin curved DoubleSide paper while keeping smooth 3D normal shading!
  paperMesh.visible = false;
  root.add(paperMesh);

  let currentPaperTex = null;

  function setPaperDimensions(wMm, hMm) {
    paperW = wMm;
    paperH = hMm;
  }

  function setPaperTexture(tex) {
    if (currentPaperTex && currentPaperTex !== tex) {
      currentPaperTex.dispose();
    }
    currentPaperTex = tex;
    paperMat.map = tex;
    paperMat.emissiveMap = tex;
    paperMat.needsUpdate = true;
    paperMesh.visible = true;
  }

  /**
   * Deforms the 3D thermal paper ribbon emerging UPWARD out of the chute.
   *
   * @param feed       0..1 emergence out of chute
   * @param dragX      mm horizontal tear pull
   * @param dragY      mm upward tear pull (>= 0)
   * @param rip        0..1 progressive tear crack along sawtooth blade
   * @param ripFromL   true when tearing left-to-right
   * @param torn       true once detached from blade
   * @param tornX      mm detached X drift
   * @param tornY      mm detached Y lift
   * @param tornRot    radians detached tilt
   */
  function updatePaperGeometry(feed, dragX, dragY, rip, ripFromL, torn, tornX, tornY, tornRot, tornZLift, paperOpacity) {
    const op = paperOpacity === undefined ? 1.0 : Math.max(0, Math.min(1, paperOpacity));
    if (feed <= 0.002 || op <= 0.01) {
      paperMesh.visible = false;
      return;
    }
    paperMesh.visible = true;
    paperMat.opacity = op;

    const wantAlpha = torn ? alphaTorn : alphaAttached;
    if (paperMat.alphaMap !== wantAlpha) {
      paperMat.alphaMap = wantAlpha;
      paperMat.needsUpdate = true;
    }
    const wantClip = torn ? [] : [chuteClipPlane];
    if (paperMat.clippingPlanes.length !== wantClip.length) {
      paperMat.clippingPlanes = wantClip;
      paperMat.needsUpdate = true;
    }

    const pos = paperGeo.attributes.position;
    const baseExitY = CHUTE_Y - 1.2;
    const baseExitZ = CHUTE_Z + 1.6;
    const emergedH = paperH * feed;
    const bottomY = baseExitY - (paperH - emergedH);

    const rotZ = torn ? tornRot : Math.max(-0.22, Math.min(0.22, -dragX * 0.0068));
    const cosR = Math.cos(rotZ);
    const sinR = Math.sin(rotZ);
    const pivotX = torn ? 0 : (ripFromL ? paperW * 0.48 : -paperW * 0.48);
    const pivotY = torn ? (baseExitY + paperH * 0.5) : baseExitY;
    const zBoost = tornZLift || 0;

    for (let row = 0; row <= PAPER_SEG_Y; row++) {
      // PlaneGeometry row 0 = top (+paperH/2), row PAPER_SEG_Y = bottom (-paperH/2)
      const vFrac = 1 - row / PAPER_SEG_Y; // 1 at top edge, 0 at bottom edge
      const localY = bottomY + vFrac * paperH;
      const aboveSlot = Math.max(0, localY - baseExitY);
      const uAbove = Math.min(1.2, aboveSlot / 115);

      // Authentic subtle thermal-roll forward curl toward viewer (gentle so text & QR stay razor clear!)
      const curlZ = baseExitZ + 6.4 * (1 - Math.cos(uAbove * 0.88)) + (torn ? (3.5 + zBoost) : 0);
      const curlDropY = -1.4 * uAbove * uAbove;

      for (let col = 0; col <= PAPER_SEG_X; col++) {
        const uX = col / PAPER_SEG_X; // 0 left .. 1 right
        const idx = row * (PAPER_SEG_X + 1) + col;
        let px = (uX - 0.5) * paperW;
        let py = localY + curlDropY;
        let pz = curlZ;

        // Subtle cylindrical cross-cupping (real thin paper stiffens slightly across width)
        const across = (uX - 0.5) * 2;
        pz += (1 - across * across) * 0.85 * Math.min(1, uAbove * 2);

        if (torn) {
          // Rotate, tilt gently forward toward viewer & glide smoothly upward after detachment
          const rx = px - pivotX;
          const ry = py - pivotY;
          px = pivotX + rx * cosR - ry * sinR + tornX;
          py = pivotY + rx * sinR + ry * cosR + tornY;
          pz += 3.2 * Math.sin(vFrac * Math.PI) + (vFrac - 0.5) * zBoost * 0.35;
        } else if (dragX !== 0 || dragY !== 0 || rip > 0) {
          // Progressive peel along the sawtooth blade!
          const distFromTearStart = ripFromL ? uX : (1 - uX);
          const rippedMask = Math.max(0, Math.min(1, (rip + 0.16 - distFromTearStart) * 2.2));
          const liftWeight = Math.min(1, uAbove * 1.4 + rippedMask * 0.7);
          const rx = px - pivotX;
          const ry = py - pivotY;
          const tpx = pivotX + rx * cosR - ry * sinR + dragX * 0.32 * liftWeight;
          const tpy = pivotY + rx * sinR + ry * cosR + dragY * (0.45 + 0.55 * rippedMask) * liftWeight;
          px = px + (tpx - px) * liftWeight;
          py = py + (tpy - py) * liftWeight;
          pz += (dragY * 0.12 + rip * 4.5) * rippedMask * Math.min(1, uAbove * 2.5 + 0.25);
        }

        pos.setXYZ(idx, px, py, pz);
      }
    }

    pos.needsUpdate = true;
    paperGeo.computeVertexNormals();
    paperGeo.computeBoundingSphere();
  }

  function setMechState(wheelRad, printing, ready, torn, pulse, jitterX, jitterY) {
    wheelGroup.rotation.x = wheelRad;
    platenGroup.rotation.x = wheelRad;
    chassis.position.set(jitterX, jitterY, 0);

    // Depress FEED keycap slightly while stepping
    feedKey.position.z = printing ? 0.55 : 1.2;
    cutKey.position.z = torn ? 0.65 : (ready ? 1.25 : 1.2);

    // Warm thermal print-head glow inside chute
    headGlowMat.opacity = printing ? (0.28 + 0.34 * pulse) : 0.0;

    // ACT LED color & pulse
    if (printing) {
      actLed.mat.color.setHex(0xe84a2f);
      actLed.mat.emissive.setHex(0xff5232);
      actLed.mat.emissiveIntensity = 1.1 + 1.4 * pulse;
      actLed.glowMat.opacity = 0.4 + 0.55 * pulse;
    } else if (torn) {
      actLed.mat.color.setHex(0x2de0b8);
      actLed.mat.emissive.setHex(0x2de0b8);
      actLed.mat.emissiveIntensity = 1.6;
      actLed.glowMat.opacity = 0.85;
    } else if (ready) {
      actLed.mat.color.setHex(0xe6a82e);
      actLed.mat.emissive.setHex(0xe6a82e);
      actLed.mat.emissiveIntensity = 1.15;
      actLed.glowMat.opacity = 0.6;
    } else {
      actLed.mat.color.setHex(0x3a3734);
      actLed.mat.emissive.setHex(0x111111);
      actLed.mat.emissiveIntensity = 0.1;
      actLed.glowMat.opacity = 0.0;
    }

    pwrLed.mat.emissiveIntensity = 1.35;
    pwrLed.glowMat.opacity = 0.65;
  }

  return {
    group: root,
    chassis: chassis,
    paperMesh: paperMesh,
    setPaperDimensions: setPaperDimensions,
    setPaperTexture: setPaperTexture,
    updatePaperGeometry: updatePaperGeometry,
    setMechState: setMechState,
    W: W,
    CHUTE_Y: CHUTE_Y,
  };
};
