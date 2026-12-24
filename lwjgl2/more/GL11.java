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
    public static void glLoadMatrix(FloatBuffer values) { glLoadMatrixf(values); }
    public static void glLoadMatrix(DoubleBuffer values) { glLoadMatrixd(values); }
    public static void glMultMatrix(DoubleBuffer values) { glMultMatrixd(values); }
    public static void glGetBoolean(int name, ByteBuffer values) { glGetBooleanv(name, values); }
    public static void glGetDouble(int name, DoubleBuffer values) { glGetDoublev(name, values); }
    public static void glFog(int name, IntBuffer values) { glFogiv(name, values); }
    public static void glLightModel(int name, IntBuffer values) { glLightModeliv(name, values); }
    public static void glColorPointer(int size, int stride, FloatBuffer pointer) { glColorPointer(size, GL_FLOAT, stride, pointer); }
    public static void glNormalPointer(int stride, FloatBuffer pointer) { glNormalPointer(GL_FLOAT, stride, pointer); }
    public static void glVertexPointer(int size, int stride, IntBuffer pointer) { glVertexPointer(size, GL_INT, stride, pointer); }
    public static void glVertexPointer(int size, int stride, ShortBuffer pointer) { glVertexPointer(size, GL_SHORT, stride, pointer); }
    public static void glGetLight(int target, int name, FloatBuffer values) { glGetLightfv(target, name, values); }
    public static void glGetLight(int target, int name, IntBuffer values) { glGetLightiv(target, name, values); }
    public static void glGetMaterial(int target, int name, FloatBuffer values) { glGetMaterialfv(target, name, values); }
    public static void glGetMaterial(int target, int name, IntBuffer values) { glGetMaterialiv(target, name, values); }
    public static void glMaterial(int target, int name, FloatBuffer values) { glMaterialfv(target, name, values); }
    public static void glMaterial(int target, int name, IntBuffer values) { glMaterialiv(target, name, values); }
    public static void glLight(int target, int name, IntBuffer values) { glLightiv(target, name, values); }
    public static void glGetTexEnv(int target, int name, FloatBuffer values) { glGetTexEnvfv(target, name, values); }
    public static void glGetTexEnv(int target, int name, IntBuffer values) { glGetTexEnviv(target, name, values); }
    public static void glTexEnv(int target, int name, IntBuffer values) { glTexEnviv(target, name, values); }
    public static void glGetTexGen(int target, int name, FloatBuffer values) { glGetTexGenfv(target, name, values); }
    public static void glGetTexGen(int target, int name, IntBuffer values) { glGetTexGeniv(target, name, values); }
    public static void glGetTexGen(int target, int name, DoubleBuffer values) { glGetTexGendv(target, name, values); }
    public static void glTexGen(int target, int name, IntBuffer values) { glTexGeniv(target, name, values); }
    public static void glTexGen(int target, int name, DoubleBuffer values) { glTexGendv(target, name, values); }
    public static void glGetTexParameter(int target, int name, FloatBuffer values) { glGetTexParameterfv(target, name, values); }
    public static void glGetTexParameter(int target, int name, IntBuffer values) { glGetTexParameteriv(target, name, values); }
    public static void glTexParameter(int target, int name, FloatBuffer values) { glTexParameterfv(target, name, values); }
    public static void glTexParameter(int target, int name, IntBuffer values) { glTexParameteriv(target, name, values); }
    public static void glGetTexLevelParameter(int target, int level, int name, FloatBuffer values) { glGetTexLevelParameterfv(target, level, name, values); }
    public static void glGetTexLevelParameter(int target, int level, int name, IntBuffer values) { glGetTexLevelParameteriv(target, level, name, values); }
