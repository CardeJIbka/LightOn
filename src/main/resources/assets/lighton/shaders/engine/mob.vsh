#version 150
in vec3 position;
in vec2 uv;
out vec2 texCoord;
uniform mat4 lightVP;
void main() {
    gl_Position = lightVP * vec4(position, 1.0);
    texCoord = uv;
}
