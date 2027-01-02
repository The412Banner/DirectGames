// SPDX-License-Identifier: GPL-3.0-or-later
// Host adapter for ZeroFG 1.4.0. The vendored engine remains unmodified.
#include <cstdint>
#include <type_traits>
#include <vulkan/vulkan.h>
#include "zerofg/zerofg.h"
namespace { template <typename T> T from_raw(uint64_t raw) { if constexpr(std::is_pointer_v<T>) return reinterpret_cast<T>(static_cast<uintptr_t>(raw)); else return static_cast<T>(raw); } }
extern "C" void* bwl_zerofg_create(uint64_t ir,uint64_t pr,uint64_t dr,uint64_t gr,uint32_t api,uint32_t sync2,uint32_t extfmt,int32_t* out_status){
 zerofg::CreateInfo i{};i.vulkan.instance=from_raw<VkInstance>(ir);i.vulkan.physical_device=from_raw<VkPhysicalDevice>(pr);i.vulkan.device=from_raw<VkDevice>(dr);i.vulkan.get_instance_proc_addr=reinterpret_cast<PFN_vkGetInstanceProcAddr>(static_cast<uintptr_t>(gr));i.mode=zerofg::Mode::kReallyZero;i.backend=zerofg::Backend::kCompat;i.frame_context_count=6;i.capabilities.effective_api_version=api;i.capabilities.synchronization2_enabled=sync2!=0;i.capabilities.shader_storage_image_extended_formats_enabled=extfmt!=0;zerofg::Status status=zerofg::Status::kSuccess;auto p=zerofg::Interpolator::Create(i,&status);if(out_status)*out_status=static_cast<int32_t>(status);return p.release();
}
extern "C" void bwl_zerofg_destroy(void* p){delete static_cast<zerofg::Interpolator*>(p);}
extern "C" int32_t bwl_zerofg_resize(void* p,uint32_t w,uint32_t h,int32_t fmt){if(!p)return static_cast<int32_t>(zerofg::Status::kInvalidArgument);auto* z=static_cast<zerofg::Interpolator*>(p);return static_cast<int32_t>(z->Resize(w,h,static_cast<VkFormat>(fmt),static_cast<VkFormat>(fmt)));}
extern "C" int32_t bwl_zerofg_interpolate(void* ptr,uint64_t cr,uint64_t pi,uint64_t pv,uint64_t ps,uint64_t ci,uint64_t cv,uint64_t cs,uint64_t oi,uint64_t ov,uint32_t w,uint32_t h,int32_t fmt,uint32_t usage,uint32_t context,float phase){
 if(!ptr)return static_cast<int32_t>(zerofg::Status::kInvalidArgument);
 zerofg::Image a{};a.image=from_raw<VkImage>(pi);a.view=from_raw<VkImageView>(pv);a.layout=VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;a.format=static_cast<VkFormat>(fmt);a.width=w;a.height=h;a.usage=VK_IMAGE_USAGE_SAMPLED_BIT|VK_IMAGE_USAGE_TRANSFER_DST_BIT|VK_IMAGE_USAGE_TRANSFER_SRC_BIT;a.tiling=VK_IMAGE_TILING_OPTIMAL;a.view_type=VK_IMAGE_VIEW_TYPE_2D;a.creation_facts_known=true;a.sequence=ps;
 zerofg::Image b=a;b.image=from_raw<VkImage>(ci);b.view=from_raw<VkImageView>(cv);b.sequence=cs;
 zerofg::Image o{};o.image=from_raw<VkImage>(oi);o.view=from_raw<VkImageView>(ov);o.layout=VK_IMAGE_LAYOUT_GENERAL;o.format=static_cast<VkFormat>(fmt);o.width=w;o.height=h;o.usage=usage;o.tiling=VK_IMAGE_TILING_OPTIMAL;o.view_type=VK_IMAGE_VIEW_TYPE_2D;o.creation_facts_known=true;
 return static_cast<int32_t>(static_cast<zerofg::Interpolator*>(ptr)->Interpolate(from_raw<VkCommandBuffer>(cr),context,a,b,phase,o));
}