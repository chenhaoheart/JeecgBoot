package org.jeecg.modules.airag.app.service;

import com.alibaba.fastjson.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.util.oConvertUtils;
import org.jeecg.modules.airag.app.consts.AiAppConsts;
import org.jeecg.modules.airag.app.entity.AiragApp;
import org.jeecg.modules.airag.app.mapper.AiragAppMapper;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * @Description: 通用智能体应用
 *  系统默认助手（悬浮窗、AI助手页）不再使用内置的虚拟默认应用，而是使用一条真实的 AI 应用：
 *  提示词、模型、开场白、快捷指令都在「AI应用管理」里配置，改完即生效，无需重启。
 *  应用通过元数据 metadata.generalAgent = "1" 被认定为通用智能体，全系统只有一个；
 *  打开系统页面、查询统计、生成报告等能力由代码以工具形式注入（见 JeecgBizToolsProvider）。
 * @Author: zcode
 * @Date: 2026/12/19
 */
@Slf4j
@Service
public class GeneralAgentAppService {

    @Autowired
    private AiragAppMapper airagAppMapper;

    /**
     * 当前通用智能体应用；没有配置时返回 null。
     * 每次都查库，界面上的修改立即生效；返回的是副本，调用方可以放心修改。
     *
     * @return
     * @author zcode
     * @date 2026/12/19
     */
    public AiragApp resolve() {
        try {
            List<AiragApp> apps = airagAppMapper.listGeneralAgents(null);
            if (apps == null || apps.isEmpty()) {
                return null;
            }
            for (AiragApp candidate : apps) {
                if (isGeneralAgent(candidate)) {
                    AiragApp copy = new AiragApp();
                    BeanUtils.copyProperties(candidate, copy);
                    return copy;
                }
            }
            return null;
        } catch (Exception e) {
            log.error("[通用智能体]查询通用智能体应用失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 应用是否被标记为通用智能体。只看应用自身的类型和元数据，不查库。
     *
     * @param app
     * @return
     * @author zcode
     * @date 2026/12/19
     */
    public static boolean isGeneralAgent(AiragApp app) {
        if (app == null || !AiAppConsts.APP_TYPE_CHAT_SIMPLE.equals(app.getType()) || oConvertUtils.isEmpty(app.getMetadata())) {
            return false;
        }
        try {
            return "1".equals(JSONObject.parseObject(app.getMetadata()).getString(AiAppConsts.APP_METADATA_GENERAL_AGENT));
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 去掉元数据里的通用智能体标记
     *
     * @param metadata 元数据JSON串
     * @return 新的元数据串；入参为空时原样返回
     * @author zcode
     * @date 2026/12/19
     */
    public static String removeMark(String metadata) {
        if (oConvertUtils.isEmpty(metadata)) {
            return metadata;
        }
        JSONObject json = JSONObject.parseObject(metadata);
        json.remove(AiAppConsts.APP_METADATA_GENERAL_AGENT);
        return json.toJSONString();
    }

    /**
     * 应用保存后调用：如果该应用被设为通用智能体，取消其它应用上的标记，保证全系统只有一个。
     * 否则再编辑旧的那条应用时，它会因为更新时间更新而重新抢回通用智能体的身份。
     *
     * @param app 刚保存的应用
     * @author zcode
     * @date 2026/12/19
     */
    public void keepUnique(AiragApp app) {
        if (oConvertUtils.isEmpty(app) || oConvertUtils.isEmpty(app.getId()) || !isGeneralAgent(app)) {
            return;
        }
        try {
            List<AiragApp> others = airagAppMapper.listGeneralAgents(app.getId());
            for (AiragApp other : others) {
                airagAppMapper.updateMetadataIgnoreTenant(other.getId(), removeMark(other.getMetadata()));
                log.info("[通用智能体]应用「{}」({})的通用智能体标记已转移给应用「{}」({})", other.getName(), other.getId(), app.getName(), app.getId());
            }
        } catch (Exception e) {
            // 应用本身已经保存成功，这里失败只影响“全系统唯一”，不让保存接口报错
            log.error("[通用智能体]取消其它应用上的通用智能体标记失败: {}", e.getMessage());
        }
    }
}
