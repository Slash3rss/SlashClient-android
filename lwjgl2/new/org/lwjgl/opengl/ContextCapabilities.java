package org.lwjgl.opengl;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** What the graphics can do, under the names of LWJGL 2; all that games before 1.13 ask for. */
public class ContextCapabilities {
    public final boolean GL_ARB_arrays_of_arrays, GL_ARB_base_instance, GL_ARB_blend_func_extended, GL_ARB_clear_buffer_object;
    public final boolean GL_ARB_color_buffer_float, GL_ARB_compatibility, GL_ARB_compressed_texture_pixel_storage;
    public final boolean GL_ARB_compute_shader, GL_ARB_copy_buffer, GL_ARB_copy_image, GL_ARB_depth_buffer_float;
    public final boolean GL_ARB_depth_clamp, GL_ARB_depth_texture, GL_ARB_draw_buffers, GL_ARB_draw_buffers_blend;
    public final boolean GL_ARB_draw_elements_base_vertex, GL_ARB_draw_indirect, GL_ARB_draw_instanced;
    public final boolean GL_ARB_explicit_attrib_location, GL_ARB_explicit_uniform_location, GL_ARB_fragment_layer_viewport;
    public final boolean GL_ARB_fragment_program, GL_ARB_fragment_program_shadow, GL_ARB_fragment_shader;
    public final boolean GL_ARB_framebuffer_object, GL_ARB_framebuffer_sRGB, GL_ARB_geometry_shader4, GL_ARB_gpu_shader5;
    public final boolean GL_ARB_half_float_pixel, GL_ARB_half_float_vertex, GL_ARB_instanced_arrays;
    public final boolean GL_ARB_map_buffer_alignment, GL_ARB_map_buffer_range, GL_ARB_matrix_palette, GL_ARB_multisample;
    public final boolean GL_ARB_multitexture, GL_ARB_occlusion_query, GL_ARB_occlusion_query2, GL_ARB_pixel_buffer_object;
    public final boolean GL_ARB_seamless_cube_map, GL_ARB_shader_objects, GL_ARB_shader_stencil_export;
    public final boolean GL_ARB_shader_texture_lod, GL_ARB_shadow, GL_ARB_shadow_ambient, GL_ARB_stencil_texturing;
    public final boolean GL_ARB_sync, GL_ARB_tessellation_shader, GL_ARB_texture_border_clamp, GL_ARB_texture_buffer_object;
    public final boolean GL_ARB_texture_cube_map, GL_ARB_texture_cube_map_array, GL_ARB_texture_env_combine;
    public final boolean GL_ARB_texture_non_power_of_two, GL_ARB_uniform_buffer_object, GL_ARB_vertex_blend;
    public final boolean GL_ARB_vertex_buffer_object, GL_ARB_vertex_program, GL_ARB_vertex_shader, GL_EXT_bindable_uniform;
    public final boolean GL_EXT_blend_equation_separate, GL_EXT_blend_func_separate, GL_EXT_blend_minmax;
    public final boolean GL_EXT_blend_subtract, GL_EXT_draw_instanced, GL_EXT_framebuffer_multisample;
    public final boolean GL_EXT_framebuffer_object, GL_EXT_framebuffer_sRGB, GL_EXT_geometry_shader4;
    public final boolean GL_EXT_gpu_program_parameters, GL_EXT_gpu_shader4, GL_EXT_multi_draw_arrays;
    public final boolean GL_EXT_packed_depth_stencil, GL_EXT_paletted_texture, GL_EXT_rescale_normal;
    public final boolean GL_EXT_separate_shader_objects, GL_EXT_shader_image_load_store, GL_EXT_shadow_funcs;
    public final boolean GL_EXT_shared_texture_palette, GL_EXT_stencil_clear_tag, GL_EXT_stencil_two_side, GL_EXT_stencil_wrap;
    public final boolean GL_EXT_texture_3d, GL_EXT_texture_array, GL_EXT_texture_buffer_object;
    public final boolean GL_EXT_texture_filter_anisotropic, GL_EXT_texture_integer, GL_EXT_texture_lod_bias;
    public final boolean GL_EXT_texture_sRGB, GL_EXT_vertex_shader, GL_EXT_vertex_weighting, GL_NV_fog_distance, OpenGL11;
    public final boolean OpenGL12, OpenGL13, OpenGL14, OpenGL15, OpenGL20, OpenGL21, OpenGL30, OpenGL31, OpenGL32, OpenGL33;
    public final boolean OpenGL40, OpenGL41, OpenGL42, OpenGL43, OpenGL44, OpenGL45;

    private final GLCapabilities real;
    private final Set<String> extensions;

    ContextCapabilities(GLCapabilities real) {
        this.real = real;
        String all = GL11.glGetString(GL11.GL_EXTENSIONS);
        extensions = new HashSet<>(Arrays.asList((all == null ? "" : all).split(" ")));
        GL_ARB_arrays_of_arrays = has("GL_ARB_arrays_of_arrays");
        GL_ARB_base_instance = has("GL_ARB_base_instance");
        GL_ARB_blend_func_extended = has("GL_ARB_blend_func_extended");
        GL_ARB_clear_buffer_object = has("GL_ARB_clear_buffer_object");
        GL_ARB_color_buffer_float = has("GL_ARB_color_buffer_float");
        GL_ARB_compatibility = has("GL_ARB_compatibility");
        GL_ARB_compressed_texture_pixel_storage = has("GL_ARB_compressed_texture_pixel_storage");
        GL_ARB_compute_shader = has("GL_ARB_compute_shader");
        GL_ARB_copy_buffer = has("GL_ARB_copy_buffer");
        GL_ARB_copy_image = has("GL_ARB_copy_image");
        GL_ARB_depth_buffer_float = has("GL_ARB_depth_buffer_float");
        GL_ARB_depth_clamp = has("GL_ARB_depth_clamp");
        GL_ARB_depth_texture = has("GL_ARB_depth_texture");
        GL_ARB_draw_buffers = has("GL_ARB_draw_buffers");
        GL_ARB_draw_buffers_blend = has("GL_ARB_draw_buffers_blend");
        GL_ARB_draw_elements_base_vertex = has("GL_ARB_draw_elements_base_vertex");
        GL_ARB_draw_indirect = has("GL_ARB_draw_indirect");
        GL_ARB_draw_instanced = has("GL_ARB_draw_instanced");
        GL_ARB_explicit_attrib_location = has("GL_ARB_explicit_attrib_location");
        GL_ARB_explicit_uniform_location = has("GL_ARB_explicit_uniform_location");
        GL_ARB_fragment_layer_viewport = has("GL_ARB_fragment_layer_viewport");
        GL_ARB_fragment_program = has("GL_ARB_fragment_program");
        GL_ARB_fragment_program_shadow = has("GL_ARB_fragment_program_shadow");
        GL_ARB_fragment_shader = has("GL_ARB_fragment_shader");
        GL_ARB_framebuffer_object = has("GL_ARB_framebuffer_object");
        GL_ARB_framebuffer_sRGB = has("GL_ARB_framebuffer_sRGB");
        GL_ARB_geometry_shader4 = has("GL_ARB_geometry_shader4");
        GL_ARB_gpu_shader5 = has("GL_ARB_gpu_shader5");
        GL_ARB_half_float_pixel = has("GL_ARB_half_float_pixel");
        GL_ARB_half_float_vertex = has("GL_ARB_half_float_vertex");
        GL_ARB_instanced_arrays = has("GL_ARB_instanced_arrays");
        GL_ARB_map_buffer_alignment = has("GL_ARB_map_buffer_alignment");
        GL_ARB_map_buffer_range = has("GL_ARB_map_buffer_range");
        GL_ARB_matrix_palette = has("GL_ARB_matrix_palette");
        GL_ARB_multisample = has("GL_ARB_multisample");
        GL_ARB_multitexture = has("GL_ARB_multitexture");
        GL_ARB_occlusion_query = has("GL_ARB_occlusion_query");
        GL_ARB_occlusion_query2 = has("GL_ARB_occlusion_query2");
        GL_ARB_pixel_buffer_object = has("GL_ARB_pixel_buffer_object");
        GL_ARB_seamless_cube_map = has("GL_ARB_seamless_cube_map");
        GL_ARB_shader_objects = has("GL_ARB_shader_objects");
        GL_ARB_shader_stencil_export = has("GL_ARB_shader_stencil_export");
        GL_ARB_shader_texture_lod = has("GL_ARB_shader_texture_lod");
        GL_ARB_shadow = has("GL_ARB_shadow");
        GL_ARB_shadow_ambient = has("GL_ARB_shadow_ambient");
        GL_ARB_stencil_texturing = has("GL_ARB_stencil_texturing");
        GL_ARB_sync = has("GL_ARB_sync");
        GL_ARB_tessellation_shader = has("GL_ARB_tessellation_shader");
        GL_ARB_texture_border_clamp = has("GL_ARB_texture_border_clamp");
        GL_ARB_texture_buffer_object = has("GL_ARB_texture_buffer_object");
        GL_ARB_texture_cube_map = has("GL_ARB_texture_cube_map");
        GL_ARB_texture_cube_map_array = has("GL_ARB_texture_cube_map_array");
        GL_ARB_texture_env_combine = has("GL_ARB_texture_env_combine");
        GL_ARB_texture_non_power_of_two = has("GL_ARB_texture_non_power_of_two");
        GL_ARB_uniform_buffer_object = has("GL_ARB_uniform_buffer_object");
        GL_ARB_vertex_blend = has("GL_ARB_vertex_blend");
        GL_ARB_vertex_buffer_object = has("GL_ARB_vertex_buffer_object");
        GL_ARB_vertex_program = has("GL_ARB_vertex_program");
        GL_ARB_vertex_shader = has("GL_ARB_vertex_shader");
        GL_EXT_bindable_uniform = has("GL_EXT_bindable_uniform");
        GL_EXT_blend_equation_separate = has("GL_EXT_blend_equation_separate");
        GL_EXT_blend_func_separate = has("GL_EXT_blend_func_separate");
        GL_EXT_blend_minmax = has("GL_EXT_blend_minmax");
        GL_EXT_blend_subtract = has("GL_EXT_blend_subtract");
        GL_EXT_draw_instanced = has("GL_EXT_draw_instanced");
        GL_EXT_framebuffer_multisample = has("GL_EXT_framebuffer_multisample");
        GL_EXT_framebuffer_object = has("GL_EXT_framebuffer_object");
        GL_EXT_framebuffer_sRGB = has("GL_EXT_framebuffer_sRGB");
        GL_EXT_geometry_shader4 = has("GL_EXT_geometry_shader4");
        GL_EXT_gpu_program_parameters = has("GL_EXT_gpu_program_parameters");
        GL_EXT_gpu_shader4 = has("GL_EXT_gpu_shader4");
        GL_EXT_multi_draw_arrays = has("GL_EXT_multi_draw_arrays");
        GL_EXT_packed_depth_stencil = has("GL_EXT_packed_depth_stencil");
        GL_EXT_paletted_texture = has("GL_EXT_paletted_texture");
        GL_EXT_rescale_normal = has("GL_EXT_rescale_normal");
        GL_EXT_separate_shader_objects = has("GL_EXT_separate_shader_objects");
        GL_EXT_shader_image_load_store = has("GL_EXT_shader_image_load_store");
        GL_EXT_shadow_funcs = has("GL_EXT_shadow_funcs");
        GL_EXT_shared_texture_palette = has("GL_EXT_shared_texture_palette");
        GL_EXT_stencil_clear_tag = has("GL_EXT_stencil_clear_tag");
        GL_EXT_stencil_two_side = has("GL_EXT_stencil_two_side");
        GL_EXT_stencil_wrap = has("GL_EXT_stencil_wrap");
        GL_EXT_texture_3d = has("GL_EXT_texture_3d");
        GL_EXT_texture_array = has("GL_EXT_texture_array");
        GL_EXT_texture_buffer_object = has("GL_EXT_texture_buffer_object");
        GL_EXT_texture_filter_anisotropic = has("GL_EXT_texture_filter_anisotropic");
        GL_EXT_texture_integer = has("GL_EXT_texture_integer");
        GL_EXT_texture_lod_bias = has("GL_EXT_texture_lod_bias");
        GL_EXT_texture_sRGB = has("GL_EXT_texture_sRGB");
        GL_EXT_vertex_shader = has("GL_EXT_vertex_shader");
        GL_EXT_vertex_weighting = has("GL_EXT_vertex_weighting");
        GL_NV_fog_distance = has("GL_NV_fog_distance");
        OpenGL11 = has("OpenGL11");
        OpenGL12 = has("OpenGL12");
        OpenGL13 = has("OpenGL13");
        OpenGL14 = has("OpenGL14");
        OpenGL15 = has("OpenGL15");
        OpenGL20 = has("OpenGL20");
        OpenGL21 = has("OpenGL21");
        OpenGL30 = has("OpenGL30");
        OpenGL31 = has("OpenGL31");
        OpenGL32 = has("OpenGL32");
        OpenGL33 = has("OpenGL33");
        OpenGL40 = has("OpenGL40");
        OpenGL41 = has("OpenGL41");
        OpenGL42 = has("OpenGL42");
        OpenGL43 = has("OpenGL43");
        OpenGL44 = has("OpenGL44");
        OpenGL45 = has("OpenGL45");
    }

    private boolean has(String name) {
        try {
            return GLCapabilities.class.getField(name).getBoolean(real);
        } catch (ReflectiveOperationException e) {
            return extensions.contains(name); // LWJGL 3 does not know every old one
        }
    }
}
