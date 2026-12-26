#version 150
uniform sampler2D skin;
in vec2 texCoord;
void main() {
    if (textureLod(skin, texCoord, 0.0).a < 0.10) discard;
}
