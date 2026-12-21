package org.jeecg.modules.airag.voice.controller;

import lombok.extern.slf4j.Slf4j;
import org.apache.shiro.SecurityUtils;
import org.jeecg.common.api.vo.Result;
import org.jeecg.common.system.vo.LoginUser;
import org.jeecg.modules.airag.voice.exception.VoiceAsrException;
import org.jeecg.modules.airag.voice.service.IVoiceService;
import org.jeecg.modules.airag.voice.vo.AsrStatusVo;
import org.jeecg.modules.airag.voice.vo.VoiceGenerateVo;
import org.jeecg.modules.airag.voice.vo.VoiceRecognizeResultVo;
import org.jeecg.modules.airag.voice.vo.VoiceRecognizeVo;
import org.jeecg.modules.airag.voice.vo.VoiceResultVo;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import com.alibaba.fastjson2.JSONObject;

import java.util.List;

/**
 * 文生语音控制器
 */
@Slf4j
@RestController
@RequestMapping("/airag/voice")
public class VoiceController {

    @Autowired
    private IVoiceService voiceService;

    /**
     * 文本生成语音
     */
    @PostMapping("/generate")
    public Result<VoiceResultVo> generate(@RequestBody VoiceGenerateVo vo) {
        // 参数校验
        if (vo.getContent() == null || vo.getContent().isBlank()) {
            return Result.error("合成文本不能为空");
        }
        if (vo.getSpeed() != null && (vo.getSpeed() < 0.25 || vo.getSpeed() > 4.0)) {
            return Result.error("倍速范围须在0.25~4.0之间");
        }

        try {
            VoiceResultVo result = voiceService.textToSpeech(vo);
            return Result.OK(result);
        } catch (Exception e) {
            log.error("文生语音失败", e);
            return Result.error("语音生成失败: " + e.getMessage());
        }
    }

    //update-begin---author:wangshuai ---date:2026-04-15  for：【QQYUN-14568】语音生成改为异步，支持切换菜单后重新获取结果-----------
    /**
     * 异步提交语音生成任务，立即返回 taskId
     */
    @PostMapping("/generateAsync")
    public Result<String> generateAsync(@RequestBody VoiceGenerateVo vo) {
        if (vo.getContent() == null || vo.getContent().isBlank()) {
            return Result.error("合成文本不能为空");
        }
        if (vo.getSpeed() != null && (vo.getSpeed() < 0.25 || vo.getSpeed() > 4.0)) {
            return Result.error("倍速范围须在0.25~4.0之间");
        }
        String taskId = voiceService.generateAsync(vo);
        return Result.OK(taskId);
    }

    /**
     * 查询异步语音任务结果
     */
    @GetMapping("/queryTask/{taskId}")
    public Result<?> queryVoiceTask(@PathVariable String taskId) {
        return voiceService.getVoiceTaskResult(taskId);
    }
    //update-end---author:wangshuai ---date:2026-04-15  for：【QQYUN-14568】语音生成改为异步，支持切换菜单后重新获取结果-----------

    /**
     * 查询当前用户的语音生成记录
     */
    @GetMapping("/listByUser")
    public Result<List<JSONObject>> getVoiceRecords() {
        String userId = ((LoginUser) SecurityUtils.getSubject().getPrincipal()).getId();
        List<JSONObject> records = voiceService.getVoiceRecords(userId);
        return Result.OK(records);
    }

    /**
     * 删除语音生成记录
     */
    @DeleteMapping("/deleteVoiceRecord")
    public Result<String> deleteVoiceRecord(@RequestParam String recordId) {
        String userId = ((LoginUser) SecurityUtils.getSubject().getPrincipal()).getId();
        boolean deleted = voiceService.deleteVoiceRecord(userId, recordId);
        return deleted ? Result.OK("删除成功") : Result.error("记录不存在");
    }

    /**
     * 语音识别能力与限制探测
     */
    @GetMapping("/asr/status")
    public Result<AsrStatusVo> asrStatus() {
        return Result.OK(voiceService.getAsrStatus());
    }

    /**
     * 整段语音识别（火山方舟 ASR）
     *
     * @param file 当前语音会话完整音频
     */
    @PostMapping("/recognize")
    public Result<VoiceRecognizeResultVo> recognize(
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(value = "format", required = false) String format,
            @RequestParam(value = "language", required = false) String language,
            @RequestParam(value = "context", required = false) String context,
            @RequestParam(value = "sessionId", required = false) String sessionId,
            @RequestParam(value = "segmentIndex", required = false) Integer segmentIndex,
            @RequestParam(value = "appId", required = false) String appId,
            @RequestParam(value = "conversationId", required = false) String conversationId,
            @RequestParam(value = "clientRequestId", required = false) String clientRequestId) {
        String userId = null;
        try {
            Object principal = SecurityUtils.getSubject().getPrincipal();
            if (principal instanceof LoginUser) {
                userId = ((LoginUser) principal).getId();
            }
        } catch (Exception e) {
            log.warn("语音识别获取登录用户失败", e);
        }
        if (userId == null) {
            return Result.error(401, "登录已失效，请重新登录");
        }
        VoiceRecognizeVo vo = new VoiceRecognizeVo();
        vo.setFormat(format);
        vo.setLanguage(language);
        vo.setContext(context);
        vo.setSessionId(sessionId);
        vo.setSegmentIndex(segmentIndex);
        vo.setAppId(appId);
        vo.setConversationId(conversationId);
        vo.setClientRequestId(clientRequestId);
        try {
            VoiceRecognizeResultVo result = voiceService.recognizeSpeech(file, vo, userId);
            return Result.OK(result);
        } catch (VoiceAsrException e) {
            return Result.error(e.getCode(), e.getMessage());
        } catch (Exception e) {
            log.error("语音识别失败", e);
            return Result.error(50201, "语音识别服务暂不可用，请重试或文字输入");
        }
    }
}
