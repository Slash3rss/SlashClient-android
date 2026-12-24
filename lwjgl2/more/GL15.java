    public static void glGetBufferParameter(int target, int name, IntBuffer values) { glGetBufferParameteriv(target, name, values); }
    public static int glGetBufferParameter(int target, int name) { return glGetBufferParameteri(target, name); }
    public static void glGetQuery(int target, int name, IntBuffer values) { glGetQueryiv(target, name, values); }
    public static int glGetQuery(int target, int name) { return glGetQueryi(target, name); }
    public static void glGetQueryObject(int target, int name, IntBuffer values) { glGetQueryObjectiv(target, name, values); }
    public static void glGetQueryObjectu(int target, int name, IntBuffer values) { glGetQueryObjectuiv(target, name, values); }
