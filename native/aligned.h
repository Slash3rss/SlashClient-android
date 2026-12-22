// Android refuses alignments below 8, which the game's Vulkan memory library asks for and desktop Linux allows.
#pragma once
#include <malloc.h>
#include <stdlib.h>
static inline int slash_memalign(void** out, size_t alignment, size_t size) { return posix_memalign(out, alignment < 16 ? 16 : alignment, size); }
#define posix_memalign slash_memalign
