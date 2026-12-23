// Checks libslashgl.so without the game: makes a context, draws and reads the pixels back. native/gl/test/run.sh runs it.
//   gltest [pictures]   (how many pictures the speed part draws, 20 when left out)
#include <GLES3/gl32.h>
#include <android/native_window.h>
#include <dlfcn.h>
#include <media/NdkImageReader.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include "../slashgl.h"

#define LINE 0x1B01
static int bad;
#define CHECK(ok, ...) do { int fine = !!(ok); bad += !fine; printf("%s ", fine ? "ok  " : "FAIL"); printf(__VA_ARGS__); printf("\n"); fflush(stdout); } while (0)
#define SAME(p, r, g, b) (abs((p)[0] - (r)) < 3 && abs((p)[1] - (g)) < 3 && abs((p)[2] - (b)) < 3)

#define CALLS(X) X(GetString) X(GetStringi) X(GetIntegerv) X(GetError) X(CreateShader) X(ShaderSource) X(CompileShader) X(GetShaderiv) X(GetShaderInfoLog) \
  X(CreateProgram) X(AttachShader) X(LinkProgram) X(GetProgramiv) X(GetProgramInfoLog) X(UseProgram) X(BindAttribLocation) \
  X(GenVertexArrays) X(BindVertexArray) X(GenBuffers) X(BindBuffer) X(BufferData) X(BufferSubData) X(BindBufferBase) X(BindBufferRange) X(MapBufferRange) X(UnmapBuffer) \
  X(EnableVertexAttribArray) X(VertexAttribPointer) X(VertexAttribDivisor) X(GetUniformBlockIndex) X(UniformBlockBinding) X(GetUniformLocation) X(Uniform1i) X(Uniform4f) \
  X(GenTextures) X(ActiveTexture) X(BindTexture) X(TexImage2D) X(TexSubImage2D) X(TexParameteri) X(TexBuffer) X(GenFramebuffers) X(BindFramebuffer) X(FramebufferTexture2D) \
  X(CheckFramebufferStatus) X(Viewport) X(ClearColor) X(Clear) X(Enable) X(Disable) X(DepthFunc) X(BlendFuncSeparate) X(DrawArrays) X(DrawElementsBaseVertex) \
  X(DrawArraysInstanced) X(ReadPixels) X(BlitFramebuffer) X(FenceSync) X(ClientWaitSync) X(Finish) X(CopyBufferSubData) X(GenSamplers)
#define DECLARE(n) static __typeof__(&gl##n) n;
CALLS(DECLARE)
// desktop only, so the phone's own headers do not have them
static void (*ClearDepth)(double);
static void (*MultiDrawElementsBaseVertex)(GLenum, const GLsizei*, GLenum, const void* const*, GLsizei, const GLint*);
static void (*GetTexImage)(GLenum, GLint, GLenum, GLenum, void*);
static void (*PolygonMode)(GLenum, GLenum);
static void (*LogicOp)(GLenum);
static void* (*MapBuffer)(GLenum, GLenum);
static void (*BufferStorage)(GLenum, GLsizeiptr, const void*, GLbitfield);

static GLuint shader(GLenum type, const char* text) {
    GLuint s = CreateShader(type);
    GLint good;
    char log[1000] = "";
    ShaderSource(s, 1, &text, NULL);
    CompileShader(s);
    GetShaderiv(s, GL_COMPILE_STATUS, &good);
    if (!good) GetShaderInfoLog(s, sizeof log, NULL, log);
    CHECK(good, "shader %.12s %s", text, log);
    return s;
}
static GLuint program(const char* v, const char* f) {
    GLuint p = CreateProgram();
    GLint good;
    char log[1000] = "";
    AttachShader(p, shader(GL_VERTEX_SHADER, v));
    AttachShader(p, shader(GL_FRAGMENT_SHADER, f));
    BindAttribLocation(p, 0, "Position");
    BindAttribLocation(p, 1, "UV");
    LinkProgram(p);
    GetProgramiv(p, GL_LINK_STATUS, &good);
    if (!good) GetProgramInfoLog(p, sizeof log, NULL, log);
    CHECK(good, "program %s", log);
    return p;
}
static void pixel(int x, int y, unsigned char* p) { ReadPixels(x, y, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, p); }
static double now(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec + t.tv_nsec / 1e9; }

int main(int argc, char** argv) {
    int pictures = argc > 1 ? atoi(argv[1]) : 20;
    AImageReader *reader, *second;
    ANativeWindow *window, *other;
    // a window nobody sees; its pictures can be looked at from the other side, as the screen would
    uint64_t use = AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN | AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE;
    if (AImageReader_newWithUsage(640, 360, AIMAGE_FORMAT_RGBA_8888, use, 4, &reader) || AImageReader_newWithUsage(320, 200, AIMAGE_FORMAT_RGBA_8888, use, 4, &second)) return printf("no window\n"), 2;
    AImageReader_getWindow(reader, &window);
    AImageReader_getWindow(second, &other);

    CHECK(!slashgl_create(window, 9, 9, 1, NULL), "OpenGL 9.9 is refused: %s", slashgl_error());
    void* c = slashgl_create(window, 3, 2, 1, NULL);
    if (!c) return printf("FAIL no context: %s\n", slashgl_error()), 1;
    CHECK(slashgl_make_current(c), "current");
#define LOAD(n) n = slashgl_proc("gl" #n); if (!n) CHECK(0, "gl" #n);
    CALLS(LOAD)
    LOAD(ClearDepth) LOAD(MultiDrawElementsBaseVertex) LOAD(GetTexImage) LOAD(PolygonMode) LOAD(LogicOp) LOAD(MapBuffer) LOAD(BufferStorage)
    printf("GL_VERSION  %s\nGL_RENDERER %s\nGLSL        %s\n", GetString(GL_VERSION), GetString(GL_RENDERER), GetString(GL_SHADING_LANGUAGE_VERSION));
    GLint n = 0, size = 0;
    GetIntegerv(GL_NUM_EXTENSIONS, &n);
    GetIntegerv(GL_MAX_TEXTURE_SIZE, &size);
    printf("%d extensions, textures up to %d:", n, size);
    for (int i = 0; i < n; i++) {
        const char* e = (const char*)GetStringi(GL_EXTENSIONS, i);
        if (strstr("GL_ARB_buffer_storage GL_ARB_multi_draw_indirect GL_ARB_direct_state_access GL_ARB_shader_storage_buffer_object GL_ARB_compute_shader GL_KHR_debug GL_ARB_clip_control GL_ARB_texture_storage GL_ARB_vertex_attrib_binding", e)) printf(" %s", e + 3);
    }
    printf("\n");

    // the game's own way of drawing: 150 shaders, a uniform block, a texture, triangles with a base vertex, depth
    GLuint p = program(
        "#version 150\nin vec3 Position; in vec2 UV; layout(std140) uniform Block { mat4 ModelViewMat; vec4 ColorModulator; }; out vec2 uv;\n"
        "void main() { gl_Position = ModelViewMat * vec4(Position, 1.0); uv = UV; }",
        "#version 150\nuniform sampler2D Sampler0; layout(std140) uniform Block { mat4 ModelViewMat; vec4 ColorModulator; }; in vec2 uv; out vec4 fragColor;\n"
        "void main() { vec4 c = texture(Sampler0, uv); if (c.a < 0.1) discard; fragColor = c * ColorModulator; }");
    GLuint vao, vbo, ibo, ubo, tex[4], fbo[2];
    GenVertexArrays(1, &vao); BindVertexArray(vao);
    GenBuffers(1, &vbo); BindBuffer(GL_ARRAY_BUFFER, vbo);
    // four corners that must never be drawn, then a near and a far square
    float corners[12][5] = {[4] = {-1, -1, 0, 0, 0}, {0, -1, 0, 1, 0}, {0, 1, 0, 1, 1}, {-1, 1, 0, 0, 1}, {-1, -1, .5f, 0, 0}, {1, -1, .5f, 1, 0}, {1, 1, .5f, 1, 1}, {-1, 1, .5f, 0, 1}};
    BufferData(GL_ARRAY_BUFFER, sizeof corners, NULL, GL_STATIC_DRAW);
    void* m = MapBufferRange(GL_ARRAY_BUFFER, 0, sizeof corners, GL_MAP_WRITE_BIT | GL_MAP_INVALIDATE_BUFFER_BIT);
    CHECK(m, "glMapBufferRange");
    if (m) memcpy(m, corners, sizeof corners);
    CHECK(UnmapBuffer(GL_ARRAY_BUFFER), "glUnmapBuffer");
    EnableVertexAttribArray(0); VertexAttribPointer(0, 3, GL_FLOAT, 0, 20, 0);
    EnableVertexAttribArray(1); VertexAttribPointer(1, 2, GL_FLOAT, 0, 20, (void*)12);
    unsigned short index[] = {0, 1, 2, 2, 3, 0};
    GenBuffers(1, &ibo); BindBuffer(GL_ELEMENT_ARRAY_BUFFER, ibo); BufferData(GL_ELEMENT_ARRAY_BUFFER, sizeof index, index, GL_STATIC_DRAW);
    float block[20] = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 1, .5f, 1, 1};
    GenBuffers(1, &ubo); BindBuffer(GL_UNIFORM_BUFFER, ubo); BufferData(GL_UNIFORM_BUFFER, sizeof block, block, GL_DYNAMIC_DRAW);
    UseProgram(p);
    UniformBlockBinding(p, GetUniformBlockIndex(p, "Block"), 3); BindBufferBase(GL_UNIFORM_BUFFER, 3, ubo);
    Uniform1i(GetUniformLocation(p, "Sampler0"), 2);
    GenTextures(4, tex);
    ActiveTexture(GL_TEXTURE2);
    unsigned char red[] = {255, 200, 0, 255};
    BindTexture(GL_TEXTURE_2D, tex[0]);
    TexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 1, 1, 0, 0x80E1 /* BGRA */, 0x8367 /* 8_8_8_8_REV, how the game sends pictures */, NULL);
    TexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, red);
    TexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST); TexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    ActiveTexture(GL_TEXTURE0);
    BindTexture(GL_TEXTURE_2D, tex[1]); TexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 256, 256, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL);
    TexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    BindTexture(GL_TEXTURE_2D, tex[2]); TexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT, 256, 256, 0, GL_DEPTH_COMPONENT, GL_FLOAT, NULL);
    TexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    GenFramebuffers(2, fbo); BindFramebuffer(GL_FRAMEBUFFER, fbo[0]);
    FramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex[1], 0);
    FramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, tex[2], 0);
    CHECK(CheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE, "framebuffer with depth");
    Viewport(0, 0, 256, 256);
    ClearColor(0, 0, 1, 1); ClearDepth(1);
    Clear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
    Enable(GL_DEPTH_TEST); DepthFunc(GL_LEQUAL);
    DrawElementsBaseVertex(GL_TRIANGLES, 6, GL_UNSIGNED_SHORT, 0, 4);
    unsigned char a[4], b[4];
    pixel(64, 128, a); pixel(192, 128, b);
    CHECK(SAME(a, 255, 100, 0), "textured square %d %d %d", a[0], a[1], a[2]);
    CHECK(SAME(b, 0, 0, 255), "nothing drawn beside it %d %d %d", b[0], b[1], b[2]);
    // the far square, in another colour: hidden where the near one is
    block[16] = 0; BufferData(GL_UNIFORM_BUFFER, sizeof block, block, GL_DYNAMIC_DRAW);
    const GLsizei counts[] = {6}; const void* starts[] = {0}; const GLint bases[] = {8};
    MultiDrawElementsBaseVertex(GL_TRIANGLES, counts, GL_UNSIGNED_SHORT, starts, 1, bases);
    pixel(64, 128, a); pixel(192, 128, b);
    CHECK(SAME(a, 255, 100, 0), "depth keeps the near square %d %d %d", a[0], a[1], a[2]);
    CHECK(SAME(b, 0, 100, 0), "far square beside it, second uniform block %d %d %d", b[0], b[1], b[2]);
    unsigned char* all = malloc(256 * 256 * 4);
    BindTexture(GL_TEXTURE_2D, tex[1]); GetTexImage(GL_TEXTURE_2D, 0, GL_RGBA, GL_UNSIGNED_BYTE, all);
    CHECK(SAME(all + 4 * (128 * 256 + 192), 0, 100, 0), "glGetTexImage");

    // 330 shaders, instances (clouds and Sodium), a texture buffer, a sampler left without a texture
    GLuint q = program(
        "#version 330 core\nlayout(location = 2) in vec4 shift; const vec2 at[3] = vec2[](vec2(-1,-1), vec2(0,-1), vec2(-1,1));\n"
        "void main() { gl_Position = vec4(at[gl_VertexID] + shift.xy, 0.0, 1.0); }",
        "#version 330 core\nuniform samplerBuffer data; uniform sampler2D empty; layout(location = 0) out vec4 color;\n"
        "void main() { color = texelFetch(data, 1) + vec4(texture(empty, vec2(0.5)).rgb, 0.0); }");
    UseProgram(q);
    GLuint extra[2]; GenBuffers(2, extra);
    float data[] = {1, 1, 1, 1, 0, 1, 1, 1}, shift[] = {0, 0, 0, 0, 1, 0, 0, 0};
    BindBuffer(GL_TEXTURE_BUFFER, extra[0]); BufferData(GL_TEXTURE_BUFFER, sizeof data, data, GL_STATIC_DRAW);
    ActiveTexture(GL_TEXTURE5); BindTexture(GL_TEXTURE_BUFFER, tex[3]); TexBuffer(GL_TEXTURE_BUFFER, GL_RGBA32F, extra[0]);
    Uniform1i(GetUniformLocation(q, "data"), 5); Uniform1i(GetUniformLocation(q, "empty"), 7);
    BindBuffer(GL_ARRAY_BUFFER, extra[1]); BufferData(GL_ARRAY_BUFFER, sizeof shift, shift, GL_STATIC_DRAW);
    GLuint vao2; GenVertexArrays(1, &vao2); BindVertexArray(vao2);
    EnableVertexAttribArray(2); VertexAttribPointer(2, 4, GL_FLOAT, 0, 16, 0); VertexAttribDivisor(2, 1);
    Clear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
    DrawArraysInstanced(GL_TRIANGLES, 0, 3, 2);
    pixel(20, 60, a); pixel(148, 60, b);
    CHECK(SAME(a, 0, 255, 255), "first instance %d %d %d", a[0], a[1], a[2]);
    CHECK(SAME(b, 0, 255, 255), "second instance %d %d %d", b[0], b[1], b[2]);
    GLuint kept = 0; char* ring = NULL;
    if (BufferStorage) {
        GenBuffers(1, &kept); BindBuffer(GL_COPY_READ_BUFFER, kept);
        BufferStorage(GL_COPY_READ_BUFFER, 1 << 20, NULL, 0x40 | 0x80 | GL_MAP_WRITE_BIT);
        ring = MapBufferRange(GL_COPY_READ_BUFFER, 0, 1 << 20, 0x40 | 0x80 | GL_MAP_WRITE_BIT);
        CHECK(ring, "buffer that stays mapped");
    }
    // Mali drew nothing with the depth test off, neither here nor when copying to the window
    Disable(GL_DEPTH_TEST);
    for (int i = 0; i < 2; i++) {
        unsigned char off[4];
        BindFramebuffer(GL_FRAMEBUFFER, i ? 0 : fbo[0]); Clear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        DrawArraysInstanced(GL_TRIANGLES, 0, 3, 2); pixel(20, 60, off);
        CHECK(SAME(off, 0, 255, 255), "no depth test, %s %d %d %d", i ? "window" : "texture", off[0], off[1], off[2]);
    }
    BindFramebuffer(GL_FRAMEBUFFER, fbo[0]); Enable(GL_DEPTH_TEST);
    // 1.20 maps buffers for writing only; on a graphics card with its own memory that gave nothing and ended the game
    static unsigned char bytes7[65536];
    memset(bytes7, 7, sizeof bytes7);
    GLuint plain; GenBuffers(1, &plain); BindBuffer(GL_ARRAY_BUFFER, plain); BufferData(GL_ARRAY_BUFFER, sizeof bytes7, bytes7, GL_STATIC_DRAW); Finish();
    unsigned char* w = MapBuffer(GL_ARRAY_BUFFER, 0x88B9 /* WRITE_ONLY */);
    CHECK(w, "glMapBuffer for writing");
    if (w) { w[100] = 9; UnmapBuffer(GL_ARRAY_BUFFER); }
    unsigned char* back = MapBufferRange(GL_ARRAY_BUFFER, 99, 3, GL_MAP_READ_BIT);
    CHECK(back && back[0] == 7 && back[1] == 9 && back[2] == 7, "only the written byte changed %d %d %d", back ? back[0] : -1, back ? back[1] : -1, back ? back[2] : -1);
    if (back) UnmapBuffer(GL_ARRAY_BUFFER);
    BindBuffer(GL_ARRAY_BUFFER, vbo);
    // both are missing on Mali: they may do nothing, but must not end the game
    PolygonMode(GL_FRONT_AND_BACK, LINE); Enable(0x0BF2 /* COLOR_LOGIC_OP */); LogicOp(0x150B /* OR_REVERSE */);
    DrawArraysInstanced(GL_TRIANGLES, 0, 3, 2); Finish();
    Disable(0x0BF2); PolygonMode(GL_FRONT_AND_BACK, 0x1B02);
    CHECK(GetError() == 0, "no OpenGL errors");

    // the window: what the screen would get. The game draws into its own framebuffer and copies it over.
    BindFramebuffer(GL_READ_FRAMEBUFFER, fbo[0]); BindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
    CHECK(CheckFramebufferStatus(GL_DRAW_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE, "window framebuffer");
    ClearColor(1, 0, 1, 1);
    for (int i = 0; i < 3; i++) { BindFramebuffer(GL_DRAW_FRAMEBUFFER, 0); Clear(GL_COLOR_BUFFER_BIT); BlitFramebuffer(0, 0, 256, 256, 0, 0, 256, 256, GL_COLOR_BUFFER_BIT, GL_NEAREST); slashgl_swap(c); }
    Finish(); usleep(200000);
    AImage* image = NULL;
    AImageReader_acquireLatestImage(reader, &image);
    CHECK(image, "the picture reached the window");
    if (image) {
        uint8_t* bytes; int length, stride, w, h;
        AImage_getPlaneData(image, 0, &bytes, &length); AImage_getPlaneRowStride(image, 0, &stride);
        AImage_getWidth(image, &w); AImage_getHeight(image, &h);
        uint8_t *corner = bytes + 20 * stride + 600 * 4, *drawn = bytes + (h - 60) * stride + 20 * 4;
        CHECK(w == 640 && h == 360, "window size %dx%d", w, h);
        CHECK(SAME(corner, 255, 0, 255), "background %d %d %d", corner[0], corner[1], corner[2]);
        CHECK(SAME(drawn, 0, 255, 255), "copied picture, upright %d %d %d", drawn[0], drawn[1], drawn[2]);
        AImage_delete(image);
    }
    // Android takes the window in the middle of a picture, and the game goes back and forth between its own picture and the
    // window: that destroyed the window's views twice and ended the game soon after
    for (int i = 0; i < 12; i++) {
        AImageReader* gone; ANativeWindow* lost;
        if (AImageReader_newWithUsage(640, 360, AIMAGE_FORMAT_RGBA_8888, use, 4, &gone)) break;
        AImageReader_getWindow(gone, &lost);
        slashgl_window(c, lost);
        for (int f = 0; f < 4; f++) {
            if (f == 2) AImageReader_delete(gone);
            for (int k = 0; k < 2; k++) { BindFramebuffer(GL_FRAMEBUFFER, 0); Clear(GL_COLOR_BUFFER_BIT); BindFramebuffer(GL_FRAMEBUFFER, fbo[0]); DrawArraysInstanced(GL_TRIANGLES, 0, 3, 2); }
            slashgl_swap(c);
        }
        slashgl_window(c, NULL);
    }
    Finish(); CHECK(GetError() == 0, "lived through 12 lost windows");
    // the player leaves the game and comes back to a new window
    slashgl_window(c, NULL);
    BindFramebuffer(GL_FRAMEBUFFER, 0); Clear(GL_COLOR_BUFFER_BIT); slashgl_swap(c);
    slashgl_window(c, other);
    ClearColor(1, 1, 0, 1);
    for (int i = 0; i < 2; i++) { BindFramebuffer(GL_FRAMEBUFFER, 0); Viewport(0, 0, 320, 200); Clear(GL_COLOR_BUFFER_BIT); slashgl_swap(c); }
    Finish(); usleep(200000);
    image = NULL;
    AImageReader_acquireLatestImage(second, &image);
    CHECK(image, "the picture reached the new window");
    if (image) {
        uint8_t* bytes; int length, w;
        AImage_getPlaneData(image, 0, &bytes, &length); AImage_getWidth(image, &w);
        CHECK(w == 320 && SAME(bytes + 400, 255, 255, 0), "new window %d wide, %d %d %d", w, bytes[400], bytes[401], bytes[402]);
        AImage_delete(image);
    }

    // speed: many small draws with new values each, the way the game draws entities and the interface
    GLuint u = program("#version 150\nin vec3 Position; void main() { gl_Position = vec4(Position, 1.0); }", "#version 150\nuniform vec4 color; out vec4 o; void main() { o = color; }");
    slashgl_window(c, NULL);
    BindFramebuffer(GL_FRAMEBUFFER, fbo[0]); Viewport(0, 0, 256, 256);
    BindVertexArray(vao); UseProgram(p); BindBuffer(GL_UNIFORM_BUFFER, ubo);
    Finish();
    GLint color = GetUniformLocation(u, "color");
    for (int way = 0; way < 4; way++) {  // 1.20 sets plain uniforms, newer versions fill uniform blocks
        UseProgram(way == 0 ? u : p);
        double t = now();
        for (int f = 0; f < pictures; f++) {
            Clear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
            for (int i = 0; i < 1000; i++) {
                block[17] = i / 1000.f;
                if (way == 0) Uniform4f(color, 1, i / 1000.f, 0, 1);
                if (way == 1) BufferSubData(GL_UNIFORM_BUFFER, 64, 16, block + 16);
                if (way == 2) BufferData(GL_UNIFORM_BUFFER, sizeof block, block, GL_DYNAMIC_DRAW);
                if (way == 3) { memcpy(ring + i * 256, block, sizeof block); BindBufferRange(GL_UNIFORM_BUFFER, 3, kept, i * 256, sizeof block); }
                DrawElementsBaseVertex(GL_TRIANGLES, 6, GL_UNSIGNED_SHORT, 0, 4);
            }
            slashgl_swap(c);
        }
        Finish();
        printf("speed: %.2f ms for a picture of 1000 draws, %s\n", (now() - t) * 1000 / pictures, way == 0 ? "glUniform" : way == 1 ? "glBufferSubData" : way == 2 ? "glBufferData" : "glBindBufferRange on a mapped buffer");
    }
    CHECK(GetError() == 0, "no OpenGL errors at the end");

    void* d = slashgl_create(NULL, 3, 2, 1, c);
    CHECK(d && slashgl_make_current(d) && slashgl_make_current(NULL), "second context that shares, without a window");
    slashgl_destroy(d);
    slashgl_destroy(c);
    void* e = slashgl_create(window, 3, 3, 1, NULL);
    CHECK(e && slashgl_make_current(e), "a context again, on the first window, 3.3");
    slashgl_destroy(e);
    printf(bad ? "%d FAILED\n" : "ALL GOOD\n", bad);
    return bad != 0;
}
