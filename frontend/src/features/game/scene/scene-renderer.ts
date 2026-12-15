import type { Region } from "../model/messages";

const MAX_RINGS = 16;

const VERTEX_SHADER = `#version 300 es
in vec2 a_position;          // clip space: -1..1, y points up
out vec2 v_uv;               // image space: 0..1, y points down (matches the server's coordinates)
void main() {
  v_uv = vec2((a_position.x + 1.0) * 0.5, (1.0 - a_position.y) * 0.5);
  gl_Position = vec4(a_position, 0.0, 1.0);
}`;

const FRAGMENT_SHADER = `#version 300 es
precision mediump float;
in vec2 v_uv;
out vec4 outColor;
uniform sampler2D u_image;
uniform vec4 u_rings[${MAX_RINGS}];   // bounding boxes: x, y, w, h. Found objects first, then the answers nobody found
uniform int u_ringCount;
uniform int u_foundCount;
const float DASHES = 14.0;
void main() {
  vec4 color = texture(u_image, v_uv);
  for (int i = 0; i < ${MAX_RINGS}; i++) {
    if (i >= u_ringCount) break;
    vec4 box = u_rings[i];
    vec2 center = box.xy + box.zw * 0.5;
    vec2 radius = box.zw * 0.5 + 0.01;                // a little padding around the object
    float d = length((v_uv - center) / radius);       // exactly 1.0 on the ellipse's edge
    float aa = fwidth(d);                             // about one screen pixel, for smooth edges
    // A peach band with a navy edge each side, so the ring reads on light and dark parts of the picture.
    float edge = smoothstep(0.84 - aa, 0.84, d) - smoothstep(1.06, 1.06 + aa, d);
    float ring = smoothstep(0.88 - aa, 0.88, d) - smoothstep(1.02, 1.02 + aa, d);
    vec3 ringColor = vec3(0.957, 0.749, 0.596);                    // peach #F4BF98
    if (i >= u_foundCount) {                          // dashed, so it doesn't rely on colour alone
      vec2 p = (v_uv - center) / radius;
      ringColor = vec3(0.969, 0.949, 0.910);                       // cream #F7F2E8
      ring *= step(0.4, fract(atan(p.y, p.x) / 6.2831853 * DASHES));
    }
    color.rgb = mix(color.rgb, vec3(0.055, 0.129, 0.247), edge);   // navy #0E213F
    color.rgb = mix(color.rgb, ringColor, ring);
  }
  outColor = color;
}`;

export type SceneRenderer = {
  setImage(image: HTMLImageElement): void;
  setRings(found: readonly Region[], unfound: readonly Region[]): void;
  resize(): void;
  dispose(): void;
};

/** Owns one WebGL2 context. Draws only when something changes: no animation loop needed. */
export function createSceneRenderer(canvas: HTMLCanvasElement): SceneRenderer {
  const gl = canvas.getContext("webgl2");
  if (!gl) throw new Error("WebGL2 is not available in this browser");

  const program = createProgram(gl, VERTEX_SHADER, FRAGMENT_SHADER);
  const ringsLocation = gl.getUniformLocation(program, "u_rings");
  const ringCountLocation = gl.getUniformLocation(program, "u_ringCount");
  const foundCountLocation = gl.getUniformLocation(program, "u_foundCount");
  const imageLocation = gl.getUniformLocation(program, "u_image");

  // A full-screen quad: two triangles as a strip covering clip space.
  const vao = gl.createVertexArray();
  const buffer = gl.createBuffer();
  gl.bindVertexArray(vao);
  gl.bindBuffer(gl.ARRAY_BUFFER, buffer);
  gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 1, -1, -1, 1, 1, 1]), gl.STATIC_DRAW);
  const positionLocation = gl.getAttribLocation(program, "a_position");
  gl.enableVertexAttribArray(positionLocation);
  gl.vertexAttribPointer(positionLocation, 2, gl.FLOAT, false, 0, 0);
  gl.bindVertexArray(null);

  const texture = gl.createTexture();
  let hasImage = false;
  const ringData = new Float32Array(MAX_RINGS * 4);
  let ringCount = 0;
  let foundCount = 0;

  function draw() {
    if (!gl || !hasImage) return;
    gl.viewport(0, 0, canvas.width, canvas.height);
    gl.useProgram(program);
    gl.bindVertexArray(vao);
    gl.activeTexture(gl.TEXTURE0);
    gl.bindTexture(gl.TEXTURE_2D, texture);
    gl.uniform1i(imageLocation, 0);
    gl.uniform4fv(ringsLocation, ringData);
    gl.uniform1i(ringCountLocation, ringCount);
    gl.uniform1i(foundCountLocation, foundCount);
    gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
  }

  return {
    setImage(image) {
      gl.bindTexture(gl.TEXTURE_2D, texture);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
      gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, image);
      hasImage = true;
      draw();
    },
    setRings(found, unfound) {
      const regions = [...found, ...unfound];
      ringData.fill(0);
      foundCount = found.length;
      ringCount = Math.min(regions.length, MAX_RINGS);
      regions.slice(0, MAX_RINGS).forEach((r, i) => ringData.set([r.x, r.y, r.w, r.h], i * 4));
      draw();
    },
    resize() {
      // CSS pixels × devicePixelRatio = real pixels; otherwise the image looks blurry on HiDPI screens.
      const dpr = window.devicePixelRatio || 1;
      const width = Math.round(canvas.clientWidth * dpr);
      const height = Math.round(canvas.clientHeight * dpr);
      if (canvas.width !== width || canvas.height !== height) {
        canvas.width = width;
        canvas.height = height;
      }
      draw();
    },
    dispose() {
      gl.deleteTexture(texture);
      gl.deleteBuffer(buffer);
      gl.deleteVertexArray(vao);
      gl.deleteProgram(program);
    },
  };
}

function createProgram(gl: WebGL2RenderingContext, vertexSource: string, fragmentSource: string): WebGLProgram {
  const program = gl.createProgram();
  gl.attachShader(program, compileShader(gl, gl.VERTEX_SHADER, vertexSource));
  gl.attachShader(program, compileShader(gl, gl.FRAGMENT_SHADER, fragmentSource));
  gl.linkProgram(program);
  if (!gl.getProgramParameter(program, gl.LINK_STATUS)) {
    throw new Error(`Program link failed: ${gl.getProgramInfoLog(program)}`);
  }
  return program;
}

function compileShader(gl: WebGL2RenderingContext, type: GLenum, source: string): WebGLShader {
  const shader = gl.createShader(type);
  if (!shader) throw new Error("Could not create shader");
  gl.shaderSource(shader, source);
  gl.compileShader(shader);
  if (!gl.getShaderParameter(shader, gl.COMPILE_STATUS)) {
    throw new Error(`Shader compile failed: ${gl.getShaderInfoLog(shader)}`);
  }
  return shader;
}
