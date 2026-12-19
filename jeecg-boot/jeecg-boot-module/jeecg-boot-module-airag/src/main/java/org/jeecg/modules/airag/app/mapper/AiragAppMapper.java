package org.jeecg.modules.airag.app.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.jeecg.modules.airag.app.entity.AiragApp;

import java.util.List;

/**
 * @Description: AI应用
 * @Author: jeecg-boot
 * @Date:   2025-02-26
 * @Version: V1.0
 */
public interface AiragAppMapper extends BaseMapper<AiragApp> {

    /**
     * 根据ID查询app信息(忽略租户)
     * @param id
     * @return
     * @author chenrui
     * @date 2025/4/21 16:03
     */
    @InterceptorIgnore(tenantLine = "true")
    AiragApp getByIdIgnoreTenant(String id);

    //update-begin---author:zcode---date:20261219---for:【通用智能体】按元数据标记查找通用智能体应用-----------
    /**
     * 查询被标记为通用智能体的应用(忽略租户)，按更新时间倒序
     * @param excludeId 需要排除的应用id，可为空
     * @return
     * @author zcode
     * @date 2026/12/19
     */
    @InterceptorIgnore(tenantLine = "true")
    List<AiragApp> listGeneralAgents(@Param("excludeId") String excludeId);

    /**
     * 只更新应用的元数据(忽略租户)
     * @param id 应用id
     * @param metadata 元数据JSON串
     * @return
     * @author zcode
     * @date 2026/12/19
     */
    @InterceptorIgnore(tenantLine = "true")
    int updateMetadataIgnoreTenant(@Param("id") String id, @Param("metadata") String metadata);
    //update-end---author:zcode---date:20261219---for:【通用智能体】按元数据标记查找通用智能体应用-----------

}
