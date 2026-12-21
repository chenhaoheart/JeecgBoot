package org.jeecg.modules.airag.voice.service;

import com.alibaba.fastjson2.JSONObject;
import org.jeecg.common.api.vo.Result;
import org.jeecg.modules.airag.voice.vo.AsrStatusVo;
import org.jeecg.modules.airag.voice.vo.VoiceGenerateVo;
import org.jeecg.modules.airag.voice.vo.VoiceRecognizeResultVo;
import org.jeecg.modules.airag.voice.vo.VoiceRecognizeVo;
import org.jeecg.modules.airag.voice.vo.VoiceResultVo;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 文生语音服务接口
 */
public interface IVoiceService {
    /**
     * 文本转语音
     * @param vo 请求参数
     * @return 生成结果
     */
    VoiceResultVo textToSpeech(VoiceGenerateVo vo);

    //update-begin---author:wangshuai ---date:2026-04-15  for：【QQYUN-14568】语音生成改为异步，支持切换菜单后重新获取结果-----------
    /**
     * 异步提交语音生成任务，立即返回 taskId
     * @param vo 请求参数
     * @return taskId
     */
    String generateAsync(VoiceGenerateVo vo);

    /**
     * 查询异步语音任务结果
     * @param taskId 任务ID
     * @return 结果（pending / success / failed）
     */
    Result<?> getVoiceTaskResult(String taskId);
    //update-end---author:wangshuai ---date:2026-04-15  for：【QQYUN-14568】语音生成改为异步，支持切换菜单后重新获取结果-----------

    /**
     * 查询用户语音生成记录列表
     * @return 记录列表
     */
    List<JSONObject> getVoiceRecords(String userId);

    /**
     * 删除用户语音生成记录
     * @param userId 用户ID
     * @param recordId 记录ID
     * @return 是否删除成功
     */
    boolean deleteVoiceRecord(String userId, String recordId);

    /**
     * 查询语音识别能力与限制配置
     *
     * @return ASR 状态
     */
    AsrStatusVo getAsrStatus();

    /**
     * 整段语音识别（火山方舟 ASR）
     *
     * @param file   当前语音会话完整音频
     * @param params 请求参数
     * @param userId 当前用户ID，用于限流
     * @return 识别结果
     */
    VoiceRecognizeResultVo recognizeSpeech(MultipartFile file, VoiceRecognizeVo params, String userId);
}
