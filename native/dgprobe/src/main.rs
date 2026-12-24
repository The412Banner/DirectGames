//! Checks that a graphics driver works in a plain process: loads it, lists what DirectGames needs
//! from it, and paints one display buffer.

use ash::vk;
use std::ffi::{c_void, CStr};
use std::process::exit;

#[repr(C)]
struct BufferDesc { width: u32, height: u32, layers: u32, format: u32, usage: u64, stride: u32, rfu0: u32, rfu1: u64 }

extern "C" {
    fn AHardwareBuffer_allocate(desc: *const BufferDesc, out: *mut *mut c_void) -> i32;
    fn AHardwareBuffer_describe(buffer: *mut c_void, desc: *mut BufferDesc);
    fn AHardwareBuffer_lock(buffer: *mut c_void, usage: u64, fence: i32, rect: *const c_void, out: *mut *mut c_void) -> i32;
    fn AHardwareBuffer_unlock(buffer: *mut c_void, fence: *mut i32) -> i32;
    fn AHardwareBuffer_release(buffer: *mut c_void);
}

const USAGE_CPU_READ: u64 = 3;
const USAGE_GPU_SAMPLED: u64 = 1 << 8;
const USAGE_GPU_COLOR: u64 = 1 << 9;
const USAGE_OVERLAY: u64 = 1 << 11;
const FORMAT_RGBA8: u32 = 1;

const NEEDED: [&CStr; 9] = [
    c"VK_ANDROID_external_memory_android_hardware_buffer",
    c"VK_KHR_external_semaphore_fd",
    c"VK_KHR_external_fence_fd",
    c"VK_EXT_queue_family_foreign",
    c"VK_EXT_map_memory_placed",
    c"VK_EXT_external_memory_host",
    // For OpenGL (Zink).
    c"VK_EXT_robustness2",
    c"VK_EXT_custom_border_color",
    c"VK_EXT_line_rasterization",
];

fn fail(what: &str) -> ! {
    eprintln!("FAIL {what}");
    exit(2)
}

fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let source = match args.as_slice() {
        [] => dgdriver::Source::Phone,
        [flag, file] if flag == "--driver" => dgdriver::Source::File(file.into()),
        _ => fail("usage: dgprobe [--driver FILE]"),
    };
    let driver = dgdriver::open(&source).unwrap_or_else(|e| fail(&e.to_string()));
    println!("opened: {}", driver.how);
    // SAFETY: single-threaded test program; every handle is used as the Vulkan specification asks.
    match unsafe { run(driver.gipa) } {
        Ok(()) => println!("PASS"),
        Err(e) => fail(&e),
    }
}

unsafe fn run(gipa: vk::PFN_vkGetInstanceProcAddr) -> Result<(), String> {
    let e = |what: &'static str| move |r: vk::Result| format!("{what}: {r:?}");
    let entry = ash::Entry::from_static_fn(ash::StaticFn { get_instance_proc_addr: gipa });
    let app = vk::ApplicationInfo::default().api_version(vk::API_VERSION_1_1);
    let instance = entry.create_instance(&vk::InstanceCreateInfo::default().application_info(&app), None).map_err(e("instance"))?;
    let gpu = *instance.enumerate_physical_devices().map_err(e("devices"))?.first().ok_or("no GPU")?;
    let mut id = vk::PhysicalDeviceDriverProperties::default();
    let mut props = vk::PhysicalDeviceProperties2::default().push_next(&mut id);
    instance.get_physical_device_properties2(gpu, &mut props);
    let p = props.properties;
    println!("gpu: {} · driver {} {} · Vulkan {}.{}.{}", CStr::from_ptr(p.device_name.as_ptr()).to_string_lossy(),
        CStr::from_ptr(id.driver_name.as_ptr()).to_string_lossy(), CStr::from_ptr(id.driver_info.as_ptr()).to_string_lossy(),
        vk::api_version_major(p.api_version), vk::api_version_minor(p.api_version), vk::api_version_patch(p.api_version));
    let have = instance.enumerate_device_extension_properties(gpu).map_err(e("extensions"))?;
    let has = |n: &CStr| have.iter().any(|x| x.extension_name_as_c_str() == Ok(n));
    for n in NEEDED {
        println!("  {} {}", if has(n) { "yes" } else { "NO " }, n.to_string_lossy());
    }
    let mut names = vec![vk::ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_NAME.as_ptr()];
    if has(c"VK_EXT_queue_family_foreign") { names.push(c"VK_EXT_queue_family_foreign".as_ptr()); }
    let family = instance.get_physical_device_queue_family_properties(gpu).iter()
        .position(|q| q.queue_flags.contains(vk::QueueFlags::GRAPHICS)).ok_or("no graphics queue")? as u32;
    let queues = [vk::DeviceQueueCreateInfo::default().queue_family_index(family).queue_priorities(&[1.0])];
    let dev = instance.create_device(gpu, &vk::DeviceCreateInfo::default().queue_create_infos(&queues).enabled_extension_names(&names), None).map_err(e("device"))?;
    let queue = dev.get_device_queue(family, 0);

    let desc = BufferDesc { width: 1280, height: 720, layers: 1, format: FORMAT_RGBA8,
        usage: USAGE_CPU_READ | USAGE_GPU_SAMPLED | USAGE_GPU_COLOR | USAGE_OVERLAY, stride: 0, rfu0: 0, rfu1: 0 };
    let mut buffer = std::ptr::null_mut();
    let rc = AHardwareBuffer_allocate(&desc, &mut buffer);
    if rc != 0 { return Err(format!("display buffer: {rc}")); }

    let ahb = ash::android::external_memory_android_hardware_buffer::Device::new(&instance, &dev);
    let mut fmt = vk::AndroidHardwareBufferFormatPropertiesANDROID::default();
    let mut bp = vk::AndroidHardwareBufferPropertiesANDROID::default().push_next(&mut fmt);
    ahb.get_android_hardware_buffer_properties(buffer as *const _, &mut bp).map_err(e("buffer properties"))?;
    let (size, types) = (bp.allocation_size, bp.memory_type_bits);
    let mut ext = vk::ExternalMemoryImageCreateInfo::default().handle_types(vk::ExternalMemoryHandleTypeFlags::ANDROID_HARDWARE_BUFFER_ANDROID);
    let image = dev.create_image(&vk::ImageCreateInfo::default().push_next(&mut ext).image_type(vk::ImageType::TYPE_2D)
        .format(vk::Format::R8G8B8A8_UNORM).extent(vk::Extent3D { width: 1280, height: 720, depth: 1 }).mip_levels(1).array_layers(1)
        .samples(vk::SampleCountFlags::TYPE_1).tiling(vk::ImageTiling::OPTIMAL)
        .usage(vk::ImageUsageFlags::COLOR_ATTACHMENT | vk::ImageUsageFlags::TRANSFER_DST | vk::ImageUsageFlags::SAMPLED), None).map_err(e("image"))?;
    let mut import = vk::ImportAndroidHardwareBufferInfoANDROID::default().buffer(buffer as *mut _);
    let mut dedicated = vk::MemoryDedicatedAllocateInfo::default().image(image);
    let memory = dev.allocate_memory(&vk::MemoryAllocateInfo::default().allocation_size(size).memory_type_index(types.trailing_zeros())
        .push_next(&mut import).push_next(&mut dedicated), None).map_err(e("import"))?;
    dev.bind_image_memory(image, memory, 0).map_err(e("bind"))?;

    let pool = dev.create_command_pool(&vk::CommandPoolCreateInfo::default().queue_family_index(family), None).map_err(e("pool"))?;
    let cmd = dev.allocate_command_buffers(&vk::CommandBufferAllocateInfo::default().command_pool(pool).command_buffer_count(1)).map_err(e("commands"))?[0];
    dev.begin_command_buffer(cmd, &vk::CommandBufferBeginInfo::default()).map_err(e("begin"))?;
    let range = vk::ImageSubresourceRange { aspect_mask: vk::ImageAspectFlags::COLOR, base_mip_level: 0, level_count: 1, base_array_layer: 0, layer_count: 1 };
    let to = vk::ImageMemoryBarrier::default().image(image).subresource_range(range).old_layout(vk::ImageLayout::UNDEFINED)
        .new_layout(vk::ImageLayout::TRANSFER_DST_OPTIMAL).dst_access_mask(vk::AccessFlags::TRANSFER_WRITE)
        .src_queue_family_index(vk::QUEUE_FAMILY_IGNORED).dst_queue_family_index(vk::QUEUE_FAMILY_IGNORED);
    dev.cmd_pipeline_barrier(cmd, vk::PipelineStageFlags::TOP_OF_PIPE, vk::PipelineStageFlags::TRANSFER, vk::DependencyFlags::empty(), &[], &[], &[to]);
    let color = vk::ClearColorValue { float32: [1.0, 0.0, 1.0, 1.0] };
    dev.cmd_clear_color_image(cmd, image, vk::ImageLayout::TRANSFER_DST_OPTIMAL, &color, &[range]);
    let foreign = if has(c"VK_EXT_queue_family_foreign") { vk::QUEUE_FAMILY_FOREIGN_EXT } else { vk::QUEUE_FAMILY_EXTERNAL };
    let out = vk::ImageMemoryBarrier::default().image(image).subresource_range(range).old_layout(vk::ImageLayout::TRANSFER_DST_OPTIMAL)
        .new_layout(vk::ImageLayout::GENERAL).src_access_mask(vk::AccessFlags::TRANSFER_WRITE)
        .src_queue_family_index(family).dst_queue_family_index(foreign);
    dev.cmd_pipeline_barrier(cmd, vk::PipelineStageFlags::TRANSFER, vk::PipelineStageFlags::BOTTOM_OF_PIPE, vk::DependencyFlags::empty(), &[], &[], &[out]);
    dev.end_command_buffer(cmd).map_err(e("end"))?;
    let fence = dev.create_fence(&vk::FenceCreateInfo::default(), None).map_err(e("fence"))?;
    let cmds = [cmd];
    dev.queue_submit(queue, &[vk::SubmitInfo::default().command_buffers(&cmds)], fence).map_err(e("submit"))?;
    dev.wait_for_fences(&[fence], true, 5_000_000_000).map_err(e("wait"))?;

    let mut real = std::mem::zeroed::<BufferDesc>();
    AHardwareBuffer_describe(buffer, &mut real);
    let mut data = std::ptr::null_mut();
    let rc = AHardwareBuffer_lock(buffer, USAGE_CPU_READ, -1, std::ptr::null(), &mut data);
    if rc != 0 { return Err(format!("reading the buffer: {rc}")); }
    let pixels = std::slice::from_raw_parts(data as *const u32, (real.stride * real.height) as usize);
    let wrong = (0..real.height).flat_map(|y| (0..real.width).map(move |x| (y * real.stride + x) as usize))
        .filter(|&i| pixels[i] != 0xffff_00ff).count();
    AHardwareBuffer_unlock(buffer, std::ptr::null_mut());
    println!("painted {}x{} (stride {}), wrong pixels: {wrong}", real.width, real.height, real.stride);
    dev.destroy_fence(fence, None);
    dev.destroy_command_pool(pool, None);
    dev.destroy_image(image, None);
    dev.free_memory(memory, None);
    AHardwareBuffer_release(buffer);
    dev.destroy_device(None);
    instance.destroy_instance(None);
    if wrong == 0 { Ok(()) } else { Err(format!("{wrong} wrong pixels")) }
}
