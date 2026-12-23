package org.jeecg.modules.airag.router.spi;

import org.jeecg.modules.airag.router.model.CapabilityDescriptor;

import java.util.List;

/**
 * 工具能力只读描述 SPI：由 system-biz 实现，向路由运营台提供系统全量 Java 工具规格与授权说明。
 * 与按登录用户动态构建的工具执行集合不同，这里不执行工具、不依赖请求身份。
 */
public interface CapabilityDescriptorProvider {

    List<CapabilityDescriptor> describeJavaTools();
}
