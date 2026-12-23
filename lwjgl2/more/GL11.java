    public static void glColorPointer(int size, boolean unsigned, int stride, ByteBuffer pointer) {
        glColorPointer(size, unsigned ? GL_UNSIGNED_BYTE : GL_BYTE, stride, pointer);
    }
    public static void glNormalPointer(int stride, ByteBuffer pointer) { glNormalPointer(GL_BYTE, stride, pointer); }
    public static void glTexCoordPointer(int size, int stride, FloatBuffer pointer) { glTexCoordPointer(size, GL_FLOAT, stride, pointer); }
    public static void glTexCoordPointer(int size, int stride, ShortBuffer pointer) { glTexCoordPointer(size, GL_SHORT, stride, pointer); }
    public static void glVertexPointer(int size, int stride, FloatBuffer pointer) { glVertexPointer(size, GL_FLOAT, stride, pointer); }
    public static void glFog(int name, FloatBuffer values) { glFogfv(name, values); }
    public static void glGetFloat(int name, FloatBuffer values) { glGetFloatv(name, values); }
    public static void glGetInteger(int name, IntBuffer values) { glGetIntegerv(name, values); }
    public static void glLight(int light, int name, FloatBuffer values) { glLightfv(light, name, values); }
    public static void glLightModel(int name, FloatBuffer values) { glLightModelfv(name, values); }
    public static void glMultMatrix(FloatBuffer matrix) { glMultMatrixf(matrix); }
    public static void glTexEnv(int target, int name, FloatBuffer values) { glTexEnvfv(target, name, values); }
    public static void glTexGen(int coord, int name, FloatBuffer values) { glTexGenfv(coord, name, values); }
