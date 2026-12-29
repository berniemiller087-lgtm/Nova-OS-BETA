#include <jni.h>
#include <vulkan/vulkan.h>

#include <sstream>
#include <vector>

// Text report of the phone's Vulkan driver: one "key=value" per line, extensions as "ext=name".
extern "C" JNIEXPORT jstring JNICALL
Java_com_novaos_graphics_VulkanReport_nativeReport(JNIEnv *env, jobject) {
    VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};
    app.apiVersion = VK_API_VERSION_1_1;
    VkInstanceCreateInfo info{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
    info.pApplicationInfo = &app;
    VkInstance instance = VK_NULL_HANDLE;
    VkResult result = vkCreateInstance(&info, nullptr, &instance);
    std::ostringstream out;
    if (result != VK_SUCCESS) {
        out << "error=vkCreateInstance " << result;
        return env->NewStringUTF(out.str().c_str());
    }

    uint32_t count = 0;
    vkEnumeratePhysicalDevices(instance, &count, nullptr);
    std::vector<VkPhysicalDevice> devices(count);
    vkEnumeratePhysicalDevices(instance, &count, devices.data());
    if (count == 0) out << "error=no device";
    if (count > 0) {
        VkPhysicalDevice device = devices[0];
        VkPhysicalDeviceProperties properties;
        vkGetPhysicalDeviceProperties(device, &properties);
        out << "device=" << properties.deviceName << "\n"
            << "api=" << VK_VERSION_MAJOR(properties.apiVersion) << "." << VK_VERSION_MINOR(properties.apiVersion) << "."
            << VK_VERSION_PATCH(properties.apiVersion) << "\n"
            << "driver=" << properties.driverVersion << "\n"
            << "vendor=" << properties.vendorID << "\n"
            << "maxImage2D=" << properties.limits.maxImageDimension2D << "\n"
            << "maxPushConstants=" << properties.limits.maxPushConstantsSize << "\n";

        VkPhysicalDeviceFeatures features;
        vkGetPhysicalDeviceFeatures(device, &features);
        out << "geometryShader=" << features.geometryShader << "\n"
            << "tessellationShader=" << features.tessellationShader << "\n"
            << "dualSrcBlend=" << features.dualSrcBlend << "\n"
            << "multiViewport=" << features.multiViewport << "\n"
            << "depthClamp=" << features.depthClamp << "\n"
            << "fillModeNonSolid=" << features.fillModeNonSolid << "\n"
            << "shaderClipDistance=" << features.shaderClipDistance << "\n"
            << "shaderCullDistance=" << features.shaderCullDistance << "\n"
            << "textureCompressionBC=" << features.textureCompressionBC << "\n"
            << "robustBufferAccess=" << features.robustBufferAccess << "\n";

        uint32_t extensionCount = 0;
        vkEnumerateDeviceExtensionProperties(device, nullptr, &extensionCount, nullptr);
        std::vector<VkExtensionProperties> extensions(extensionCount);
        vkEnumerateDeviceExtensionProperties(device, nullptr, &extensionCount, extensions.data());
        for (uint32_t i = 0; i < extensionCount; i++) out << "ext=" << extensions[i].extensionName << "\n";
    }
    vkDestroyInstance(instance, nullptr);
    return env->NewStringUTF(out.str().c_str());
}
