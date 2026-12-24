/*
 * Copyright 2026 The412Banner
 * SPDX-License-Identifier: MIT
 *
 * DirectGames' own EGL platform for Mesa. It takes the place of platform_surfaceless.c: OpenGL runs
 * on Vulkan (Zink), and a window is only a number and a size that our Wine display part keeps up to
 * date. Zink hands the frames to our Vulkan part, which shows them without a copy.
 */

#include <stdlib.h>
#include <string.h>

#include "dri_screen.h"
#include "dri_util.h"
#include "egl_dri2.h"
#include "eglglobals.h"
#include "kopper_interface.h"
#include "loader.h"

/* The same struct is in wine/winedirect.drv/opengl.c. */
struct direct_window {
   uint32_t number;
   int32_t width, height;
};

static void
direct_create_info(void *draw, struct kopper_loader_info *out)
{
   struct dri2_egl_surface *surf = draw;
   VkHeadlessSurfaceCreateInfoEXT *info = (VkHeadlessSurfaceCreateInfoEXT *)&out->bos;

   if (surf->base.Type != EGL_WINDOW_BIT)
      return;
   info->sType = VK_STRUCTURE_TYPE_HEADLESS_SURFACE_CREATE_INFO_EXT;
   info->pNext = NULL;
   info->flags = ((const struct direct_window *)surf->base.NativeSurface)->number;
   out->present_opaque = true;
   /* EGL starts with one frame per screen refresh and does not say so to Zink. */
   out->initial_swap_interval = surf->base.SwapInterval;
}

static void
direct_size(struct dri_drawable *draw, int *w, int *h, void *private)
{
   struct dri2_egl_surface *surf = private;

   if (surf->base.Type == EGL_WINDOW_BIT) {
      const struct direct_window *window = surf->base.NativeSurface;
      surf->base.Width = MAX2(window->width, 1);
      surf->base.Height = MAX2(window->height, 1);
   }
   *w = surf->base.Width;
   *h = surf->base.Height;
}

static unsigned
direct_capability(void *private, enum dri_loader_cap cap)
{
   return cap == DRI_LOADER_CAP_FP16 || cap == DRI_LOADER_CAP_RGBA_ORDERING;
}

static const __DRIkopperLoaderExtension kopper_loader = {
   .SetSurfaceCreateInfo = direct_create_info,
   .GetDrawableInfo = direct_size,
   .getCapability = direct_capability,
};

static const struct dri_loader_funcs loader_funcs = {
   .image_lookup = &image_lookup_extension,
   .kopper = &kopper_loader,
};

static struct _egl_surface *
direct_create(struct _egl_display *disp, EGLint type, struct _egl_config *conf, void *window, const EGLint *attribs)
{
   struct dri2_egl_display *dpy = dri2_egl_display(disp);
   struct dri2_egl_surface *surf = calloc(1, sizeof(*surf));
   const struct dri_config *config;

   if (!surf) {
      _eglError(EGL_BAD_ALLOC, "direct surface");
      return NULL;
   }
   if (!dri2_init_surface(&surf->base, disp, type, conf, attribs, false, window))
      goto fail;
   if (!(config = dri2_get_dri_config(dri2_egl_config(conf), type, surf->base.GLColorspace))) {
      _eglError(EGL_BAD_MATCH, "direct surface: no such format");
      goto fail;
   }
   if (type == EGL_WINDOW_BIT) {
      surf->base.Width = MAX2(((struct direct_window *)window)->width, 1);
      surf->base.Height = MAX2(((struct direct_window *)window)->height, 1);
   }
   surf->base.SwapInterval = dpy->default_swap_interval;
   if (!dri2_create_drawable(dpy, config, surf, surf))
      goto fail;
   return &surf->base;

fail:
   free(surf);
   return NULL;
}

static struct _egl_surface *
direct_create_window(struct _egl_display *disp, struct _egl_config *conf, void *window, const EGLint *attribs)
{
   return direct_create(disp, EGL_WINDOW_BIT, conf, window, attribs);
}

static struct _egl_surface *
direct_create_pbuffer(struct _egl_display *disp, struct _egl_config *conf, const EGLint *attribs)
{
   return direct_create(disp, EGL_PBUFFER_BIT, conf, NULL, attribs);
}

static EGLBoolean
direct_destroy(struct _egl_display *disp, struct _egl_surface *base)
{
   struct dri2_egl_surface *surf = dri2_egl_surface(base);

   driDestroyDrawable(surf->dri_drawable);
   dri2_fini_surface(base);
   free(surf);
   return EGL_TRUE;
}

static EGLBoolean
direct_swap(struct _egl_display *disp, struct _egl_surface *base, const EGLint *rects, EGLint count)
{
   if (base->Type == EGL_WINDOW_BIT)
      kopperSwapBuffers(dri2_egl_surface(base)->dri_drawable,
                        __DRI2_FLUSH_CONTEXT | __DRI2_FLUSH_INVALIDATE_ANCILLARY, count, rects);
   return EGL_TRUE;
}

static EGLBoolean
direct_swap_interval(struct _egl_display *disp, struct _egl_surface *base, EGLint interval)
{
   kopperSetSwapInterval(dri2_egl_surface(base)->dri_drawable, interval);
   return EGL_TRUE;
}

static EGLint
direct_buffer_age(struct _egl_display *disp, struct _egl_surface *base)
{
   return kopperQueryBufferAge(dri2_egl_surface(base)->dri_drawable);
}

static const struct dri2_egl_display_vtbl direct_vtbl = {
   .create_window_surface = direct_create_window,
   .create_pbuffer_surface = direct_create_pbuffer,
   .destroy_surface = direct_destroy,
   .create_image = dri2_create_image_khr,
   .swap_buffers = direct_swap,
   .swap_interval = direct_swap_interval,
   .query_buffer_age = direct_buffer_age,
};

EGLBoolean
dri2_initialize_surfaceless(struct _egl_display *disp)
{
   /* What the screen takes; games choose from these. */
   static const enum pipe_format formats[] = {
      PIPE_FORMAT_BGRA8888_UNORM, PIPE_FORMAT_BGRX8888_UNORM,
      PIPE_FORMAT_R10G10B10A2_UNORM, PIPE_FORMAT_R16G16B16A16_FLOAT,
   };
   struct dri2_egl_display *dpy = dri2_egl_display(disp);

   dpy->fd_render_gpu = dpy->fd_display_gpu = -1;
   if (!(disp->Device = _eglFindDevice(-1, true)) || !(dpy->driver_name = strdup("zink")))
      return _eglError(EGL_NOT_INITIALIZED, "direct: no device");
   dri2_detect_swrast_kopper(disp);
   dpy->loader_funcs = &loader_funcs;
   if (!dri2_create_screen(disp))
      return _eglError(EGL_NOT_INITIALIZED, "direct: OpenGL does not start on this Vulkan driver");

   dri2_setup_screen(disp);
   dpy->min_swap_interval = 0;
   dpy->max_swap_interval = 4;
   for (unsigned f = 0; f < ARRAY_SIZE(formats); f++) {
      for (unsigned i = 0; dpy->driver_configs[i]; i++) {
         const struct gl_config *config = (const struct gl_config *)dpy->driver_configs[i];
         if (config->color_format == formats[f])
            dri2_add_config(disp, dpy->driver_configs[i], EGL_WINDOW_BIT | EGL_PBUFFER_BIT, NULL);
      }
   }
   /* Last, so nothing calls these while we are still starting. */
   dpy->vtbl = &direct_vtbl;
   return EGL_TRUE;
}
