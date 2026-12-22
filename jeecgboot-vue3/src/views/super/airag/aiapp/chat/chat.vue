<template>
  <div class="chatWrap">
    <div class="content">
      <div
        class="header-title"
        v-if="type === 'view' && ((headerTitle && !hideHeader) || hasExtraFlowInputs || showAdvertising)"
      >
        <div class="title-content">
          <span v-if="headerTitle && !hideHeader">{{headerTitle}}</span>
          <a-button 
            v-if="hasExtraFlowInputs" 
            type="text" 
            class="edit-btn" 
            @click="handleEditSettings"
            title="参数设置"
          >
            <Icon icon="ant-design:setting-outlined" :size="16" />
          </a-button>
        </div>
        <div class="header-actions">
          <div v-if="showAdvertising" class="header-advertisint">
            AI客服由
            <a style="color: #4183c4;margin-left: 2px;margin-right: 2px" href="https://jeecg.com/aigcIndex" target="_blank">
              JEECG AI
            </a>
            提供
          </div>
        </div>
      </div>
      <div class="main">
        <div id="scrollRef" ref="scrollRef" class="scrollArea">
          <template v-if="chatData.length>0">
            <div class="chatContentArea">
              <chatMessage
                v-for="(item, index) of chatData"
                :key="index"
                :date-time="item.dateTime || item.datetime"
                :text="item.content"
                :inversion="item.inversion || item.role"
                :error="item.error"
                :errorMsg="item.errorMsg"
                :currentToolTag="item.currentToolTag || currentToolTag"
                :thinkingToolTags="item.thinkingToolTags"
                :loading="item.loading"
                :appData="appData"
                :presetQuestion="item.presetQuestion"
                :images = "item.images"
                :files = "item.files"
                :retrievalText="item.retrievalText"
                :referenceKnowledge="item.referenceKnowledge"
                :eventType="item.eventType"
                :flowOutputSegments="item.flowOutputSegments"
                :showAvatar="item.showAvatar"
                :clarifyOptions="item.clarifyOptions"
                :reportProgress="item.reportProgress"
                :reportOutline="item.reportOutline"
                :reportSources="item.reportSources"
                :isLast="index === chatData.length -1"
                @send="handleOutQuestion"
                @confirm-outline="handleConfirmOutline"
              ></chatMessage>
            </div>
          </template>
          <!-- 通用智能体新建对话导航：仅通用助手新建空会话且 guide 可用时展示 -->
          <div v-if="showAgentGuide && agentGuide" class="agentGuideArea">
            <AgentGuidePanel :guide="agentGuide" @select="handleAgentGuideSelect" />
          </div>
        </div>
      </div>
      <div class="footer">
        <div class="topArea" v-if="!showAgentGuide">
          <presetQuestion @out-question="handleOutQuestion" :quickCommandData="quickCommandData"></presetQuestion>
        </div>
        <div class="bottomArea">
          <span class="sr-only" aria-live="polite">{{ voice.liveMessage.value }}</span>
          <!-- 有历史对话面板时，该开关渲染在历史面板标题栏；只有无面板（手机端/单会话）时才留在输入区 -->
          <a-button
            v-if="type === 'view' && showContextButton"
            type="text"
            class="contextBtn"
            :class="[usingContext && 'enabled']"
            aria-label="携带之前的聊天记录"
            :aria-pressed="!!usingContext"
            :title="usingContext ? '已开启：发送消息会携带之前的聊天记录，点击关闭' : '已关闭：发送消息不会携带之前的聊天记录，点击开启'"
            @click="handleUsingContext"
          >
            <svg
              xmlns="http://www.w3.org/2000/svg"
              xmlns:xlink="http://www.w3.org/1999/xlink"
              aria-hidden="true"
              role="img"
              class="iconify iconify--ri"
              width="20"
              height="20"
              viewBox="0 0 24 24"
            >
              <path
                fill="currentColor"
                d="M12 2c5.523 0 10 4.477 10 10s-4.477 10-10 10a9.956 9.956 0 0 1-4.708-1.175L2 22l1.176-5.29A9.956 9.956 0 0 1 2 12C2 6.477 6.477 2 12 2m0 2a8 8 0 0 0-8 8c0 1.335.326 2.618.94 3.766l.35.654l-.656 2.946l2.948-.654l.653.349A7.955 7.955 0 0 0 12 20a8 8 0 1 0 0-16m1 3v5h4v2h-6V7z"
              />
            </svg>
          </a-button>
          <div
            ref="chatTextareaRef"
            class="chat-textarea"
            :class="[textareaActive ? 'textarea-active' : '', compactToolbar && 'toolbar-compact']"
          >
            <!--   begin 兼容文件显示   -->
            <div class="textarea-top" v-if="(uploadUrlList && uploadUrlList.length>0) || (fileList && fileList.length>0)">
              <!-- 只拥有图片 -->
              <template v-if="(!fileList || fileList.length===0)">
                <div v-for="(item,index) in uploadUrlList" class="top-image" :key="index">
                  <img :src="getImage(item)" @click="handlePreview(item)"/>
                  <div class="upload-icon" @click="deleteImage(index)">
                    <Icon icon="ant-design:close-outlined" size="12px"></Icon>
                  </div>
                </div>
              </template>
              <!-- 拥有文件 -->
              <template v-else>
                <div class="file-card-container" style="display: flex; gap: 8px; flex-wrap: wrap;">
                  <!-- 图片渲染 -->
                  <div v-for="(url, index) in uploadUrlList" :key="'img-'+index" class="file-card">
                    <div class="file-card-icon">
                      <img :src="getImage(url)" class="file-thumb" @click="handlePreview(url)"/>
                    </div>
                    <div class="file-card-info">
                      <div class="file-name" :title="fileInfoList[index]?.name || '图片'">{{ fileInfoList[index]?.name || '图片' }}</div>
                      <div class="file-size">{{ calculateFileSize(fileInfoList[index]?.size) }}</div>
                    </div>
                    <div class="file-card-close" @click="deleteImage(index)">
                      <Icon icon="ant-design:close-outlined" size="12px"/>
                    </div>
                  </div>
                  <!-- 文件渲染 -->
                  <template v-for="(item, index) in fileList" :key="'file-'+index">
                    <div class="file-card" v-if="item.status !== 'error'">
                      <div class="file-card-icon">
                        <Icon :icon="getFileIcon(item.name)" :color="getFileIconColor(item.name)" size="32" />
                      </div>
                      <div class="file-card-info">
                        <div class="file-name" :title="item.name">{{ item.name }}</div>
                        <div class="file-size">{{ calculateFileSize(item.size) }}</div>
                      </div>
                      <div class="file-card-close" @click="deleteFile(index)">
                        <Icon icon="ant-design:close-outlined" size="12px"/>
                      </div>
                    </div>
                  </template>
                </div>
              </template>
              <!--   end 兼容文件显示   -->
            </div>
            <div class="textarea-bottom">
              <!-- 语音输入反馈条：浮于输入框上方，不挤压输入框高度 -->
              <div
                v-if="voice.showVoiceBar.value"
                class="voice-bar"
                :class="{
                  'is-recording': voice.state.value === 'recording',
                  'is-processing': voice.state.value === 'processing' || voice.state.value === 'requesting',
                }"
                role="region"
                aria-label="语音输入状态"
                @keydown.esc.stop.prevent="voice.cancel"
              >
                <template v-if="voice.state.value === 'recording'">
                  <span class="voice-rec-dot" aria-hidden="true"></span>
                  <span class="voice-wave" aria-hidden="true">
                    <i v-for="n in 5" :key="n" :style="{ transform: `scaleY(${(0.35 + Math.min(1, voice.volume.value) * (0.35 + n * 0.16)).toFixed(2)})` }"></i>
                  </span>
                  <span class="voice-time">{{ voice.elapsedText.value }} / {{ voice.maxDurationText.value }}</span>
                  <span v-if="voice.sessionTotalSec.value > 0" class="voice-session-time">
                    本次会话已录 {{ voice.sessionTotalSec.value }} 秒 / {{ voice.limits.maxSessionSec }} 秒
                  </span>
                  <span class="voice-hint">点击停止，Esc 取消</span>
                  <span class="voice-actions">
                    <button type="button" class="voice-action-btn" @click="voice.cancel">取消</button>
                    <button type="button" class="voice-action-btn primary" @click="voice.stop">停止并识别</button>
                  </span>
                </template>
                <template v-else-if="voice.state.value === 'requesting' || voice.state.value === 'processing'">
                  <span class="voice-spinner" aria-hidden="true"></span>
                  <span class="voice-status">{{ voice.processingText.value }}</span>
                  <span v-if="voice.state.value === 'requesting'" class="voice-actions">
                    <button type="button" class="voice-action-btn" @click="voice.cancel">取消</button>
                  </span>
                </template>
                <template v-else>
                  <span v-if="voice.sessionTotalSec.value > 0" class="voice-session-time">语音输入已录 {{ voice.sessionTotalSec.value }} 秒</span>
                  <span v-if="voice.degradedMode.value" class="voice-hint">当前浏览器仅支持单段语音识别</span>
                  <span class="voice-actions">
                    <button v-if="voice.retryable.value" type="button" class="voice-action-btn" @click="voice.retry">重试</button>
                    <button v-if="voice.canCorrectAll.value" type="button" class="voice-action-btn" @click="voice.correctAll">整段纠错</button>
                  </span>
                </template>
              </div>
              <a-textarea
                  ref="inputRef"
                  v-model:value="prompt"
                  :autoSize="{ minRows: 1, maxRows: 6 }"
                  :placeholder="placeholder"
                  @keydown.enter.shift.prevent="handleSubmit"
                  @focus="textareaActive = true"
                  @blur="textareaActive = false"
                  autofocus
                  :readonly="loading"
                  style="border-color: #ffffff !important;box-shadow:none"
                  @paste="paste"
                  @compositionstart="voice.handleCompositionStart"
                  @compositionend="voice.handleCompositionEnd"
              >
              </a-textarea>
              <div class="textarea-action-bar">
                <div class="left-actions">
                <a-dropdown placement="topLeft" trigger="['click']" overlayClassName="chat-upload-dropdown">
                  <template #overlay>
                    <a-menu mode="vertical">
                      <a-menu-item key="img">
                        <a-upload
                            accept=".jpg,.jpeg,.png"
                            v-if="!loading"
                            name="file"
                            v-model:file-list="fileInfoList"
                            :showUploadList="false"
                            :headers="headers"
                            :beforeUpload="beforeUpload"
                            @change="handleChange"
                            :multiple="true"
                            :action="uploadUrl"
                            :max-count="3"
                        >
                          <div style="display: flex; align-items: center">
                            <Icon icon="ant-design:picture-outlined" style="margin-right:8px;color:#3d4353" />
                            上传图片
                          </div>
                        </a-upload>
                      </a-menu-item>
                      <a-menu-item key="file">
                        <a-upload
                            accept=".txt, .pdf, .docx, .doc, .pptx, .ppt, .xlsx, .xls, .md"
                            :maxCount="3"
                            v-if="!loading"
                            name="file"
                            v-model:file-list="fileList"
                            :showUploadList="false"
                            :headers="headers"
                            :beforeUpload="beforeUploadFile"
                            @change="handleChangeFile"
                            :multiple="true"
                            :action="uploadUrl"
                        >
                          <div style="display: flex; align-items: center">
                            <Icon icon="ant-design:file-add-outlined" style="margin-right:8px;color:#3d4353" />
                            上传文件
                          </div>
                        </a-upload>
                      </a-menu-item>
                    </a-menu>
                  </template>
                  <a-button class="sendBtn" type="text">
                    <svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor" xmlns="http://www.w3.org/2000/svg"><path d="M17.3977 3.9588C15.8361 2.39727 13.3037 2.39727 11.7422 3.9588L5.03365 10.6673C2.60612 13.0952 2.60612 17.0314 5.03365 19.4592C7.46144 21.887 11.3983 21.8875 13.8262 19.4599L20.5348 12.7514C20.8472 12.439 21.3534 12.439 21.6658 12.7514C21.9781 13.0638 21.9782 13.5701 21.6658 13.8825L14.9573 20.591C11.9046 23.6435 6.95518 23.6429 3.90255 20.5903C0.850191 17.5377 0.850191 12.5889 3.90255 9.53624L10.6111 2.82771C12.7975 0.641334 16.3424 0.641334 18.5288 2.82771C20.7149 5.01409 20.7151 8.55906 18.5288 10.7454L11.8699 17.4042C10.5369 18.7372 8.37542 18.7365 7.04241 17.4035C5.70963 16.0705 5.7095 13.9096 7.04241 12.5767L13.7012 5.91785C14.0136 5.60547 14.5199 5.60557 14.8323 5.91785C15.1447 6.23027 15.1447 6.73652 14.8323 7.04894L8.1735 13.7078C7.46543 14.4159 7.46556 15.5642 8.1735 16.2724C8.88167 16.9806 10.03 16.9806 10.7381 16.2724L17.397 9.61358C18.9584 8.05211 18.959 5.52035 17.3977 3.9588Z" fill="currentColor"></path></svg>
                  </a-button>
                </a-dropdown>
                  <a-divider type="vertical" v-if="showWebSearch || showDraw "/>
                  <a-tooltip v-if="showWebSearch" :title="enableSearch ? '关闭联网搜索' : '开启联网搜索'">
                    <a-button
                        class="sendBtn webSearchBtn"
                        type="text"
                        :class="{ 'enabled': enableSearch }"
                        @click="toggleWebSearch">
                      <Icon size="16" icon="ant-design:global-outlined" :style="enableSearch ? { color: '#06f' } : { color: '#3d4353' }"></Icon>
                      <span class="action-label">联网搜索</span>
                    </a-button>
                  </a-tooltip>
                  <a-tooltip v-if="showDraw" :title="enableDraw ? '关闭图像生成' : '开启图像生成'">
                    <a-button
                        class="sendBtn webSearchBtn"
                        type="text"
                        :class="{ 'enabled': enableDraw }"
                        @click="handleGenerateImage">
                      <svg style="margin-right: 6px" :style="enableDraw ? { color: '#06f' } : { color: '#3d4353' }" width="16" height="16" viewBox="0 0 24 24" fill="currentColor" xmlns="http://www.w3.org/2000/svg" class="draw-icon"><path d="M12 2.3584C14.1681 2.35841 16.1541 2.52965 17.7266 2.72754C19.9228 3.00409 21.6336 4.66074 21.9365 6.85352C22.1348 8.28975 22.2998 10.0677 22.2998 12L22.293 12.7168C22.2586 14.3712 22.1101 15.8897 21.9365 17.1465L21.9043 17.3496C21.5268 19.4411 19.8545 21.0045 17.7266 21.2725L17.1182 21.3457C15.655 21.511 13.8972 21.6416 12 21.6416L11.1963 21.6338C9.60724 21.6034 8.13686 21.4874 6.88281 21.3457L6.27441 21.2725C4.14635 21.0046 2.47428 19.4411 2.09668 17.3496L2.06445 17.1465C1.89093 15.8897 1.74239 14.3712 1.70801 12.7168L1.7002 12C1.7002 10.3092 1.82669 8.737 1.99121 7.4082L2.06445 6.85352C2.35801 4.72923 3.9719 3.10743 6.06934 2.75684L6.27441 2.72754C7.84674 2.52969 9.83219 2.35841 12 2.3584ZM11.9775 13.3496C11.4613 13.3496 10.9378 13.4818 10.2207 13.8066C9.48747 14.1388 8.61112 14.6435 7.37793 15.3555L3.76367 17.4424C4.13152 18.6436 5.16153 19.5204 6.47363 19.6855C7.99607 19.8771 9.91342 20.042 12 20.042C14.0865 20.042 16.0039 19.8771 17.5264 19.6855C18.8303 19.5214 19.8566 18.6546 20.2305 17.4648L16.5771 15.3555C15.344 14.6435 14.4676 14.1388 13.7344 13.8066C13.0173 13.4818 12.4938 13.3496 11.9775 13.3496ZM12 3.95801C9.91342 3.95802 7.99607 4.12286 6.47363 4.31445C4.98011 4.50243 3.85117 5.61215 3.64941 7.07324C3.45876 8.45412 3.2998 10.1566 3.2998 12C3.2998 13.3468 3.38385 14.6183 3.50391 15.7441L6.57715 13.9707C7.78367 13.2741 8.73894 12.7218 9.56055 12.3496C10.3981 11.9702 11.1542 11.75 11.9775 11.75C12.8008 11.75 13.557 11.9702 14.3945 12.3496C15.2161 12.7218 16.1714 13.2741 17.3779 13.9707L20.4922 15.7686C20.6134 14.6367 20.7002 13.3565 20.7002 12C20.7002 10.1566 20.5422 8.4541 20.3516 7.07324C20.1498 5.61218 19.0198 4.50249 17.5264 4.31445C16.0039 4.12287 14.0865 3.95802 12 3.95801ZM7.73438 7.0625C8.76128 7.0625 9.59375 7.89497 9.59375 8.92188C9.59375 9.94878 8.76128 10.7812 7.73438 10.7812C6.70747 10.7812 5.875 9.94878 5.875 8.92188C5.875 7.89497 6.70747 7.0625 7.73438 7.0625Z" fill="currentColor"></path></svg>
                      <span class="action-label" style="font-size: 12px">图像生成</span>
                    </a-button>
                  </a-tooltip>
                </div>
                <div class="right-actions">
                <!-- Token 消耗圆环（Agent 上下文圆环样式）：点击弹出用量明细，放在模型芯片左侧 -->
                <a-popover
                  trigger="click"
                  placement="top"
                  :arrow="{ pointAtCenter: true }"
                  overlayClassName="ai-usage-popover"
                >
                  <template #content>
                    <div class="usage-panel">
                      <div class="usage-head">
                        <span class="usage-title">Token 消耗统计</span>
                        <span class="usage-sub">本会话累计</span>
                      </div>
                      <template v-if="usageData.totalTokens > 0">
                        <div class="usage-total">
                          <span class="usage-total-num">{{ formatTokens(usageData.totalTokens) }}</span>
                          <span class="usage-calls">{{ usageData.calls }} 次模型调用</span>
                        </div>
                        <div class="usage-bar">
                          <span class="usage-bar-in" :style="{ width: usageInPercent + '%' }"></span>
                        </div>
                        <div class="usage-breakdown">
                          <span class="dot in"></span>输入 {{ formatTokens(usageData.inputTokens) }}
                          <span class="dot out"></span>输出 {{ formatTokens(usageData.outputTokens) }}
                        </div>
                        <div class="usage-ring-row">
                          <span>圆环按 128k 上下文估算</span>
                          <span class="usage-ring-percent">{{ usagePercent }}%</span>
                        </div>
                        <div v-if="usageEstimated" class="usage-est">部分调用未返回用量，已按字符数估算</div>
                      </template>
                      <div v-else class="usage-empty">本会话还没有模型调用记录</div>
                    </div>
                  </template>
                  <button
                    type="button"
                    class="usage-ring"
                    :class="{ hot: usagePercent >= 80, empty: usageData.totalTokens <= 0 }"
                    :title="usageTitle"
                    :aria-label="usageTitle"
                  >
                    <svg viewBox="0 0 20 20" aria-hidden="true">
                      <circle class="ring-bg" cx="10" cy="10" r="7.5" />
                      <circle class="ring-in" cx="10" cy="10" r="7.5" :stroke-dasharray="ringDash" />
                    </svg>
                  </button>
                </a-popover>
                <!-- 模型 + 思考强度合并面板（仿 ZCode）：窄宽度下模型名截断显示前 4 个字，避免只剩图标看不清模型 -->
                <a-popover
                  v-if="showModelSwitch || showThoughtSwitch"
                  v-model:open="modelPanelOpen"
                  trigger="click"
                  placement="top"
                  :arrow="{ pointAtCenter: true }"
                  overlayClassName="ai-model-panel"
                >
                  <template #content>
                    <div class="model-panel">
                      <div v-if="showModelSwitch" class="mp-section">
                        <div class="mp-title">模型</div>
                        <div class="mp-list">
                          <div class="mp-row" :class="{ active: !selectedModelId }" @click="handleModelSelect(undefined)">
                            <span class="mp-name">默认</span>
                            <CheckOutlined v-if="!selectedModelId" class="mp-check" />
                          </div>
                          <div
                            v-for="m in modelOptions"
                            :key="m.id"
                            class="mp-row"
                            :class="{ active: m.id === selectedModelId }"
                            @click="handleModelSelect(m.id)"
                          >
                            <span class="mp-name">{{ m.name }}</span>
                            <span class="mp-provider">{{ m.modelName || m.provider }}</span>
                            <CheckOutlined v-if="m.id === selectedModelId" class="mp-check" />
                          </div>
                          <div v-if="!modelOptions.length" class="mp-empty">{{ modelLoading ? '加载中...' : '暂无可用模型' }}</div>
                        </div>
                      </div>
                      <div v-if="showThoughtSwitch" class="mp-section">
                        <div class="mp-title">思考强度</div>
                        <div class="mp-thoughts">
                          <button
                            v-for="opt in thoughtOptions"
                            :key="opt.value"
                            type="button"
                            class="mp-thought-btn"
                            :class="{ active: thoughtLevel === opt.value }"
                            @click="handleThoughtChange(opt.value)"
                          >
                            {{ opt.label }}
                          </button>
                        </div>
                      </div>
                    </div>
                  </template>
                  <button type="button" class="model-chip" :title="modelChipTitle">
                    <span v-if="showModelSwitch" class="chip-model">{{ modelChipLabel }}</span>
                    <span v-if="showModelSwitch && showThoughtSwitch" class="chip-sep">·</span>
                    <span v-if="showThoughtSwitch" class="chip-thought" :class="'lv-' + thoughtLevel">{{ thoughtLabel }}</span>
                    <DownOutlined class="chip-caret" />
                  </button>
                </a-popover>
                <a-button v-if="loading" type="primary" danger @click="handleStopChat" class="stopBtn">
                  <svg
                      t="1706148514627"
                      class="icon"
                      viewBox="0 0 1024 1024"
                      version="1.1"
                      xmlns="http://www.w3.org/2000/svg"
                      p-id="5214"
                      width="18"
                      height="18"
                  >
                    <path
                        d="M512 967.111111c-250.311111 0-455.111111-204.8-455.111111-455.111111s204.8-455.111111 455.111111-455.111111 455.111111 204.8 455.111111 455.111111-204.8 455.111111-455.111111 455.111111z m0-56.888889c221.866667 0 398.222222-176.355556 398.222222-398.222222s-176.355556-398.222222-398.222222-398.222222-398.222222 176.355556-398.222222 398.222222 176.355556 398.222222 398.222222 398.222222z"
                        fill="currentColor"
                        p-id="5215"
                    />
                    <path d="M341.333333 341.333333h341.333334v341.333334H341.333333z" fill="currentColor" p-id="5216"/>
                  </svg>
                </a-button>
                <a-tooltip :title="voice.voiceTooltip.value">
                  <span class="voice-btn-wrap">
                    <button
                      type="button"
                      class="voice-btn"
                      :class="{
                        recording: voice.state.value === 'recording',
                        processing: voice.state.value === 'processing' || voice.state.value === 'requesting',
                      }"
                      :disabled="voice.voiceDisabled.value"
                      :aria-label="voice.voiceTooltip.value"
                      :aria-pressed="voice.state.value === 'recording'"
                      @click="voice.toggle"
                    >
                      <span v-if="voice.state.value === 'requesting' || voice.state.value === 'processing'" class="voice-btn-spinner" aria-hidden="true"></span>
                      <svg
                        v-else
                        width="18"
                        height="18"
                        viewBox="0 0 24 24"
                        fill="none"
                        stroke="currentColor"
                        stroke-width="1.9"
                        stroke-linecap="round"
                        stroke-linejoin="round"
                        aria-hidden="true"
                      >
                        <rect x="9" y="3" width="6" height="11" rx="3"></rect>
                        <path d="M5 11a7 7 0 0 0 14 0"></path>
                        <path d="M12 18v3"></path>
                        <path d="M8.5 21h7"></path>
                      </svg>
                    </button>
                  </span>
                </a-tooltip>
                <a-button
                    @click="
              () => {
                handleSubmit();
              }
            "
                    :disabled="!prompt || voice.state.value === 'recording'"
                    :title="voice.state.value === 'recording' ? '请先结束录音' : undefined"
                    class="sendBtn"
                    type="text"
                    v-if="!loading"
                >
                  <svg
                      t="1706147858151"
                      class="icon"
                      viewBox="0 0 1024 1024"
                      version="1.1"
                      xmlns="http://www.w3.org/2000/svg"
                      p-id="4237"
                      width="18"
                      height="18"
                  >
                    <path
                        d="M865.28 202.5472c-17.1008-15.2576-41.0624-19.6608-62.5664-11.5712L177.7664 427.1104c-23.2448 8.8064-38.5024 29.696-39.6288 54.5792-1.1264 24.8832 11.9808 47.104 34.4064 58.0608l97.5872 47.7184c4.5056 2.2528 8.0896 6.0416 9.9328 10.6496l65.4336 161.1776c7.7824 19.1488 24.4736 32.9728 44.7488 37.0688 20.2752 4.096 41.0624-2.1504 55.6032-16.7936l36.352-36.352c6.4512-6.4512 16.5888-7.8848 24.576-3.3792l156.5696 88.8832c9.4208 5.3248 19.8656 8.0896 30.3104 8.0896 8.192 0 16.4864-1.6384 24.2688-5.0176 17.8176-7.68 30.72-22.8352 35.4304-41.6768l130.7648-527.1552c5.5296-22.016-1.7408-45.2608-18.8416-60.416z m-20.8896 50.7904L713.5232 780.4928c-1.536 6.2464-5.8368 11.3664-11.776 13.9264s-12.5952 2.1504-18.2272-1.024L526.9504 704.512c-9.4208-5.3248-19.8656-7.9872-30.208-7.9872-15.9744 0-31.744 6.144-43.52 17.92l-36.352 36.352c-3.8912 3.8912-8.9088 5.9392-14.2336 6.0416l55.6032-152.1664c0.512-1.3312 1.2288-2.56 2.2528-3.6864l240.3328-246.1696c8.2944-8.4992-2.048-21.9136-12.3904-16.0768L301.6704 559.8208c-4.096-3.584-8.704-6.656-13.6192-9.1136L190.464 502.9888c-11.264-5.5296-11.5712-16.1792-11.4688-19.3536 0.1024-3.1744 1.536-13.824 13.2096-18.2272L817.152 229.2736c10.4448-3.9936 18.0224 1.3312 20.8896 3.8912 2.8672 2.4576 9.0112 9.3184 6.3488 20.1728z"
                        p-id="4238"
                        fill="currentColor"
                    />
                  </svg>
                </a-button>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
  import { Ref, watch } from 'vue';
  import { computed, ref, onUnmounted, onMounted, nextTick, reactive } from 'vue';
  import { useRoute } from 'vue-router';
  import { useScroll } from './js/useScroll';
  import chatMessage from './chatMessage.vue';
  import presetQuestion from './presetQuestion.vue';
  import AgentGuidePanel from './components/AgentGuidePanel.vue';
  import type { AgentGuide, AgentGuideItem } from './generalAgent.api';
  import { CheckOutlined, DownOutlined } from '@ant-design/icons-vue';
  import { message, Tabs } from 'ant-design-vue';
  import './style/github-markdown.less';
  import './style/highlight.less';
  import './style/github-markdown.less';
  import dayjs from 'dayjs';
  import { defHttp } from '@/utils/http/axios';
  import { cloneDeep } from "lodash-es";
  import { calculateFileSize, getFileAccessHttpUrl, getFileIcon, getHeaders, getFileIconColor } from "@/utils/common/compUtils";
  import { createImgPreview } from "@/components/Preview";
  import { useAppInject } from "@/hooks/web/useAppInject";
  import { useGlobSetting } from "@/hooks/setting";
  import { Icon } from '/@/components/Icon';
  import { getChatErrorMessage } from './chatError';
  import { useVoiceInput } from './useVoiceInput';
  import { buildFlowOutputSegments } from '@jeecg/aiflow';
  import { downloadReport } from '/@/views/super/airag/shreport/ShReportAssistant.api';
  import { emitReportEvent } from '/@/views/super/airag/shreport/reportEventBus';
  import { applyReportContext, normalizeThoughtLevel, unifiedChatState } from '/@/views/super/airag/shreport/unifiedChatBridge';

  message.config({
    prefixCls: 'ai-chat-message',
  });

  const props = defineProps(['uuid', 'prologue', 'formState', 'url', 'type','historyData','chatTitle','presetQuestion','quickCommandData','showAdvertising','hasExtraFlowInputs','conversationSettings','sessionType','usingContext','showContextButton','sessionMeta','hideHeader','agentGuide']);
  const emit = defineEmits(['save','reload-message-title','edit-settings','toggle-using-context','agent-action','conversation-change','chat-title-change']);
  //【LHZP-1351】AI生成过程中用户向上滚动时不再强制滚动到底部
  const { scrollRef, scrollToBottom, scrollToBottomIfAuto } = useScroll();
  const prompt = ref<string>('');
  const loading = ref<boolean>(false);
  const inputRef = ref<Ref | null>(null);
  const headerTitle = ref<string>(props.chatTitle);
  // 标题可能在首次回复后生成，变化时同步给外层容器（悬浮窗标题栏）
  watch(headerTitle, (value) => emit('chat-title-change', value), { immediate: true });
  // 输入区宽度较窄时，底部工具栏只显示图标，文字通过 title 在悬停时展示
  const chatTextareaRef = ref<HTMLElement | null>(null);
  const compactToolbar = ref<boolean>(false);
  let toolbarResizeObserver: ResizeObserver | null = null;

  //聊天数据
  const chatData = ref<any>([]);
  // ---------- 通用智能体新建对话导航（仅通用助手路径传入；普通应用为 null，不展示） ----------
  const agentGuide = computed<AgentGuide | null>(() => (props.agentGuide as AgentGuide) || null);
  // 是否有真实对话消息（topChat(prologue) 会插入 key='prologue' 的欢迎语，不能算作已有消息）
  const hasConversationMessages = computed(() => {
    const list = chatData.value || [];
    return list.some((m: any) => m?.key !== 'prologue' && (m?.inversion === 'user' || m?.role === 'user' || m?.content || m?.role));
  });
  const showAgentGuide = computed(
    () =>
      !!agentGuide.value?.enabled &&
      Array.isArray(agentGuide.value?.groups) &&
      agentGuide.value.groups.length > 0 &&
      !loading.value &&
      !hasConversationMessages.value
  );
  function handleAgentGuideSelect(item: AgentGuideItem) {
    const prompt = (item?.prompt || item?.title || '').trim();
    if (!prompt) return;
    if (item.routeCode && item.routeArgs && typeof item.routeArgs === 'object' && Object.keys(item.routeArgs).length > 0) {
      // 复用现有结构化发送：走 routeDirect，仍然做权限/参数校验
      onConversation(prompt, prompt, { routeCode: item.routeCode, routeArgs: item.routeArgs });
    } else {
      // 普通自然语言发送，走完整路由漏斗
      onConversation(prompt);
    }
  }
  //应用数据
  const appData = ref<any>({});
  // 是否为系统默认助手页（/ai，未绑定具体AI应用）
  const isDefaultAssistant = computed(() => props.type === 'view' && !appData.value?.id);
  // 已发布/门户问答页：与助手页一样可选 agent 模型。编排预览不展示，避免和左侧「AI模型」重复
  const isChatSimpleApp = computed(() => appData.value?.type === 'chatSimple');
  const showModelSwitch = computed(() => isDefaultAssistant.value || (isChatSimpleApp.value && props.type === 'view'));
  // 可切换的已激活语言模型列表
  const modelOptions = ref<any[]>([]);
  const modelLoading = ref<boolean>(false);
  // 当前选中的模型ID（空=助手页走系统默认 / 应用页走应用配置），按应用分别持久化
  const MODEL_CACHE_KEY = 'ai_chat_selected_model_id';
  const selectedModelId = ref<string | undefined>(undefined);
  // 上下文开关状态由父组件 AiChat 统一维护，历史面板与会话区共用同一份状态
  const usingContext = computed(() => props.usingContext !== false);
  const uuid = ref<string>(props.uuid);
  const topicId = ref<string>('');
  //请求id
  const requestId = ref<string>('');
  const { getIsMobile } = useAppInject();
  const route = useRoute();

  // ---------- 语音输入（录音、整段识别、回填、撤销、整段纠错） ----------
  function getTextareaEl(): HTMLTextAreaElement | null {
    const anyRef: any = inputRef.value as any;
    return (
      anyRef?.resizableTextArea?.textArea ||
      anyRef?.textArea ||
      (anyRef?.$el?.querySelector?.('textarea') as HTMLTextAreaElement | null) ||
      (chatTextareaRef.value?.querySelector('textarea') as HTMLTextAreaElement | null) ||
      null
    );
  }
  const voice = useVoiceInput({
    prompt,
    loading,
    getInputEl: getTextareaEl,
    getContext: () => ({ appId: appData.value?.id, conversationId: uuid.value }),
  });
  // 切换会话时结束/冻结当前语音会话，释放麦克风并丢弃在途请求
  watch(
    () => uuid.value,
    () => {
      voice.resetAll();
      void voice.probeStatus();
    }
  );

  const conversationList = computed(() => chatData.value.filter((item) => item.inversion != 'user' && !!item.conversationOptions));
  const placeholder = computed(() => {
    if(getIsMobile.value){
      return '来说点什么吧...'
    } else {
      return '来说点什么吧...（Shift + Enter 发送，Enter 换行）';
    }
  });
  //token
  const headers = getHeaders();
  // 会话级 token 用量统计：后端 MESSAGE_END 携带本轮用量，前端累计展示
  const usageData = reactive({ calls: 0, inputTokens: 0, outputTokens: 0, totalTokens: 0 });
  const usageConvId = ref<string>('');
  const usageEstimated = ref<boolean>(false);
  const usageInPercent = computed(() => {
    const total = usageData.totalTokens || 0;
    if (total <= 0) return 0;
    return Math.round((usageData.inputTokens / total) * 100);
  });
  // Token 用量圆环（Agent 上下文圆环样式）：按 128k 上下文窗口估算占用比例
  const CONTEXT_BUDGET = 128000;
  const RING_CIRC = 2 * Math.PI * 7.5;
  const usagePercent = computed(() => {
    const total = usageData.totalTokens || 0;
    if (total <= 0) return 0;
    return Math.min(100, Math.round((total / CONTEXT_BUDGET) * 100));
  });
  const ringDash = computed(() => `${((RING_CIRC * usagePercent.value) / 100).toFixed(2)} ${RING_CIRC.toFixed(2)}`);
  const usageTitle = computed(() => {
    if (!usageData.totalTokens) {
      return 'Token 消耗统计（本会话暂无模型调用）';
    }
    return `累计 ${formatTokens(usageData.totalTokens)} tokens，约占 128k 上下文 ${usagePercent.value}%，点击查看统计`;
  });
  function resetUsage(convId: string) {
    usageConvId.value = convId || '';
    usageData.calls = 0;
    usageData.inputTokens = 0;
    usageData.outputTokens = 0;
    usageData.totalTokens = 0;
    usageEstimated.value = false;
  }
  function recordUsage(u) {
    if (!u || !(u.totalTokens > 0)) return;
    if (usageConvId.value !== uuid.value) {
      resetUsage(uuid.value);
    }
    usageData.calls += 1;
    usageData.inputTokens += u.inputTokens || 0;
    usageData.outputTokens += u.outputTokens || 0;
    usageData.totalTokens += u.totalTokens || 0;
    usageEstimated.value = usageEstimated.value || !!u.estimated;
  }
  /** 1 万以上按「万」展示 */
  function formatTokens(n?: number) {
    const v = n || 0;
    if (v >= 10000) {
      return (v / 10000).toFixed(1) + '万';
    }
    return v.toLocaleString();
  }
  // 切换会话时用量重新累计
  watch(
    () => uuid.value,
    (nv) => {
      if (usageConvId.value !== nv) {
        resetUsage(nv);
      }
    }
  );
  //文本域点击事件
  const textareaActive = ref<boolean>(false);

  const globSetting = useGlobSetting();
  const baseUploadUrl = globSetting.uploadUrl;
  // 匿名上传需携带 appId + shareToken；登录态可不带 shareToken
  const uploadUrl = computed(() => {
    let url = `${baseUploadUrl}/airag/chat/upload`;
    const appId = appData.value?.id;
    if (!appId) {
      return url;
    }
    const params = new URLSearchParams();
    params.set('appId', appId);
    if (appData.value?.shareToken) {
      params.set('shareToken', appData.value.shareToken);
    }
    return `${url}?${params.toString()}`;
  });
  //是否为断线重连
  const isReConnect = ref<boolean>(false);
  //是否存在思考过程
  const isThinking = ref<boolean>(false);
  //是否开启网络搜索
  const enableSearch = ref<boolean>(false);
  //是否显示网络搜索按钮（默认显示）
  const showWebSearch = ref<boolean>(true);
  //模型provider信息
  const modelProvider = ref<string>('');
  //是否显示深度思考( 只有deepsee-reason支持 )
  const showThink = ref<boolean>(false);
  //是否开启深度思考（兼容旧字段）
  const enableThink = computed(() => thoughtLevel.value !== 'off');
  //思考强度：high 高 / medium 中 / low 低 / off 关闭（会话级保存，与模型设置合并到同一面板）
  const THOUGHT_OPTIONS = [
    { value: 'high', label: '高' },
    { value: 'medium', label: '中' },
    { value: 'low', label: '低' },
    { value: 'off', label: '关闭' },
  ];
  const thoughtOptions = THOUGHT_OPTIONS;
  const thoughtLevel = ref<string>('off');
  const thoughtLabel = computed(() => {
    const hit = THOUGHT_OPTIONS.find((item) => item.value === thoughtLevel.value);
    return hit ? hit.label : '关闭';
  });
  const modelLabel = computed(() => {
    const model = modelOptions.value.find((item) => item.id === selectedModelId.value);
    if (model) {
      const provider = model.modelName || model.provider;
      return provider ? `${model.name}（${provider}）` : model.name;
    }
    return '默认';
  });
  // 模型芯片文案：宽屏展示完整模型名，窄宽度只展示前 4 个字，避免完全被图标替代后看不清模型
  const modelDisplayName = computed(() => {
    const model = modelOptions.value.find((item) => item.id === selectedModelId.value);
    return model?.name || '默认';
  });
  const modelChipLabel = computed(() => {
    if (!compactToolbar.value) {
      return modelDisplayName.value;
    }
    return Array.from(modelDisplayName.value).slice(0, 4).join('');
  });
  const modelChipTitle = computed(() => {
    const parts: string[] = [];
    if (showModelSwitch.value) {
      parts.push(`模型：${modelLabel.value}`);
    }
    if (showThoughtSwitch.value) {
      parts.push(`思考强度：${thoughtLabel.value}`);
    }
    return `${parts.join(' ｜ ')}（点击切换）`;
  });
  const modelPanelOpen = ref<boolean>(false);
  const showThoughtSwitch = computed(() => props.type === 'view' && (isDefaultAssistant.value || isChatSimpleApp.value || showModelSwitch.value));
  //模型名称
  const modelName = ref<string>('');
  //是否开启绘画
  const enableDraw = ref<boolean>(false);
  //是否显示工具栏
  const showDraw = ref<boolean>(false);
  //绘画模型的id
  const drawModelId = ref<string>('');
  //其他文件列表
  const fileUrlList = ref<any>([]);
  //文件列表（用于显示和管理）
  const fileList = ref<any>([]);

  // 当前正在调用的工具
  const currentToolTag = ref<string>('');
  //update-begin---author:wangshuai---date:20260827---for：【LHZP-1614】【AI】思考中的工具名称翻译为流程名并显示工具调用---
  // 当前一轮思考中已识别的工具展示名称
  const thinkingToolDisplayNames = new Map<string, string>();
  // 当前一轮思考消息位置
  const activeThinkingIndex = ref<number>(-1);
  //update-end---author:wangshuai---date:20260827---for：【LHZP-1614】【AI】思考中的工具名称翻译为流程名并显示工具调用---

  function handleSubmit() {
    if (voice.state.value === 'recording' || voice.state.value === 'requesting') {
      message.info('请先结束录音');
      return;
    }
    let userMessage = prompt.value;
    if (!userMessage || userMessage.trim() === '') return;
    prompt.value = '';
    onConversation(userMessage);
  }
  //update-begin---author:zcode---date:20261219---for:【对话融合】报告事件状态与跳转----------
  const REPORT_CHAPTER_NAMES = ['流域概况', '前期准备', '外业调查成果', '影响分析', '历史灾害', '防治区分析', '成果与建议'];
  function reportChapterName(no: number) {
    return `第${no}章 ${REPORT_CHAPTER_NAMES[no - 1] || ''}`.trim();
  }
  function resetReportProgressState() {
    // 新一轮发送时不需要清理历史消息上的进度卡片，后端事件会更新最后一条 AI 消息
  }
  function currentAssistantMessage() {
    for (let i = chatData.value.length - 1; i >= 0; i--) {
      const m = chatData.value[i];
      if (m && m.inversion !== 'user') {
        return { index: i, msg: m };
      }
      break;
    }
    return { index: -1, msg: null };
  }
  function updateLastAssistant(partial: Record<string, any>) {
    const idx = chatData.value.length - 1;
    if (idx < 0) {
      return;
    }
    const cur = chatData.value[idx] || {};
    updateChatSome(uuid.value, idx, { ...cur, ...partial });
  }
  function applyReportProgressEvent(data: any) {
    const p = data || {};
    emitReportEvent({ type: 'progress', payload: p });
    const no = Number(p.chapterNo);
    if (!no) {
      return;
    }
    updateLastAssistant({});
    const cur = chatData.value[chatData.value.length - 1];
    if (!cur || cur.inversion === 'user') {
      return;
    }
    const map = { ...(cur.reportProgress || {}) };
    map[no] = {
      chapterNo: no,
      status: p.status || '',
      message: p.message || '',
      text: `${reportChapterName(no)}：${p.status || ''}${p.message ? '（' + p.message + '）' : ''}`,
    };
    updateLastAssistant({ reportProgress: map });
    scrollToBottomIfAuto();
  }
  async function triggerReportDownload(data: any) {
    emitReportEvent({ type: 'download', payload: data });
    const batchNo = data?.batchNo;
    const lybm = data?.lybm;
    const reportId = data?.reportId;
    if ((!batchNo && !reportId) || (!lybm && !reportId)) {
      return;
    }
    const chapterNos = data?.chapterNos
      ? String(data.chapterNos)
          .split(',')
          .map((n: string) => Number(n.trim()))
          .filter((n: number) => n >= 1 && n <= 7)
      : undefined;
    try {
      const blob = await downloadReport(batchNo, lybm, chapterNos, reportId);
      const url = window.URL.createObjectURL(new Blob([blob as any]));
      const link = document.createElement('a');
      link.href = url;
      link.download = `山洪报告_${batchNo}.docx`;
      link.click();
      window.URL.revokeObjectURL(url);
    } catch (e) {
      console.error('下载 Word 失败', e);
      message.error('下载 Word 失败');
    }
  }
  async function persistConversationSettings(partial: Record<string, any>) {
    const convId = uuid.value;
    if (!convId || convId === '1002') {
      return;
    }
    try {
      await defHttp.post(
        {
          url: '/airag/chat/conversation/settings',
          params: { conversationId: convId, ...partial },
        },
        { isTransformResponse: false, errorMessageMode: 'none', successMessageMode: 'none' }
      );
    } catch (e) {
      // 设置保存失败不影响当前会话使用
    }
  }
  function handleThoughtChange(val: string) {
    const next = normalizeThoughtLevel(val);
    if (next === thoughtLevel.value) {
      return;
    }
    thoughtLevel.value = next;
    unifiedChatState.thoughtLevel = thoughtLevel.value;
    persistConversationSettings({ thoughtLevel: thoughtLevel.value });
  }
  //update-end---author:zcode---date:20261219---for:【对话融合】报告事件状态与跳转----------

  //update-begin---author:zcode---date:20261219---for:【通用智能体】路由上下文 pagePath/pageContext-----------
  function buildPageContext() {
    const query: any = route?.query || {};
    const ctx: Record<string, any> = {};
    if (query.boundWatershed) {
      ctx.boundWatershed = query.boundWatershed;
    }
    if (query.boundLybm) {
      ctx.boundLybm = query.boundLybm;
    }
    return ctx;
  }
  //update-end---author:zcode---date:20261219---for:【通用智能体】路由上下文 pagePath/pageContext-----------
  const handleOutQuestion = (userMessage) => {
    //update-begin---author:zcode---date:20261219---for:【对话融合】澄清选项点击回执：优先结构化路由参数，兼容旧协议-----------
    if (userMessage && typeof userMessage === 'object' && userMessage.__clarify) {
      const label = userMessage.label || userMessage.routeCode || userMessage.code || '';
      const routeCode = userMessage.routeCode || userMessage.code || '';
      const args = userMessage.args && typeof userMessage.args === 'object' ? userMessage.args : null;
      if (label && routeCode) {
        if (args && Object.keys(args).length > 0) {
          onConversation(label, label, { routeCode, routeArgs: args });
        } else {
          onConversation(label, `确认路由：${routeCode}`);
        }
      }
      return;
    }
    //update-end---author:zcode---date:20261219---for:【对话融合】澄清选项点击回执：优先结构化路由参数，兼容旧协议-----------
    onConversation(userMessage);
  };

  function handleConfirmOutline(outlinePayload: any) {
    const outline = outlinePayload?.outline || [];
    if (!outline.length) {
      return;
    }
    const args: Record<string, any> = {
      action: 'confirm_outline',
      outline,
    };
    if (unifiedChatState.lymc) {
      args.watershed = unifiedChatState.lymc;
    }
    if (unifiedChatState.lybm) {
      args.watershedCode = unifiedChatState.lybm;
    }
    if (unifiedChatState.batchNo) {
      args.batchNo = unifiedChatState.batchNo;
    }
    onConversation('确认大纲', '确认大纲', { routeCode: 'flood_report_agent', routeArgs: args });
  }

  async function onConversation(userMessage, wireContent, routeExtras?: { routeCode?: string; routeArgs?: Record<string, any> }) {
    if(!props.type && props.type != 'view'){
      if(appData.value.type && appData.value.type == 'chatSimple' && !appData.value.modelId && !selectedModelId.value) {
        messageTip("请选择AI模型");
        return;
      }
      if(appData.value.type && appData.value.type == 'chatFLow' && !appData.value.flowId) {
        messageTip("请选择关联流程");
        return;
      }
      if(!appData.value.name) {
        messageTip("请填写应用名称");
        return;
      }
    }
    
    // 检查是否需要设置额外参数
    if (props.hasExtraFlowInputs) {
      // 检查是否已设置
      if (!props.conversationSettings || Object.keys(props.conversationSettings).length === 0) {
        // 弹出设置弹窗，阻止发送
        message.warning('请先设置对话参数');
        emit('edit-settings');
        return;
      }
    }
    
    if (loading.value) return;
    loading.value = true;
    unifiedChatState.generating = true;
    resetReportProgressState();

    addChat(uuid.value, {
      dateTime: new Date().toLocaleString(),
      content: userMessage,
      images:uploadUrlList.value?uploadUrlList.value:[],
      files: fileUrlList.value ? fileUrlList.value : [],
      inversion: 'user',
      error: false,
      conversationOptions: null,
      requestOptions: { prompt: userMessage, options: null },
      eventType: 'message',
    });
    scrollToBottom();

    let options: any = {};
    const lastContext = conversationList.value[conversationList.value.length - 1]?.conversationOptions;
    if (lastContext && usingContext.value) {
      options = { ...lastContext };
    }

    addChat(uuid.value, {
      dateTime: new Date().toLocaleString(),
      content: '思考中...',
      loading: true,
      inversion: 'ai',
      error: false,
      conversationOptions: null,
      requestOptions: { prompt: userMessage, options: { ...options } },
      referenceKnowledge: [],
      eventType: 'message',
    });

    scrollToBottom();

    //发送消息
    sendMessage(wireContent || userMessage, options, routeExtras);
  }

  onUnmounted(() => {
    voice.dispose();
    toolbarResizeObserver?.disconnect();
    toolbarResizeObserver = null;
    updateChatSome(uuid.value, chatData.value.length - 1, { loading: false });
  });

  const addChat = (uuid, data) => {
    chatData.value.push({ ...data });
  };
  const updateChat = async (uuid, index, data) => {
    let lastChatData = chatData.value[index];
    if(lastChatData.showAvatar){
      data.showAvatar = lastChatData.showAvatar;
    }
    chatData.value.splice(index, 1, data);
    await scrollToBottomIfAuto();
  };
  /**
   * 顶置开场白
   * @param txt
   */
  const topChat = (txt) => {
    let data = {
      content: txt,
      key: 'prologue',
      loading: false,
      dateTime: dayjs().format('YYYY/MM/DD HH:mm:ss'),
      inversion: 'ai',
      presetQuestion: props.presetQuestion ? JSON.parse(props.presetQuestion) : "",
    };
    if (chatData.value && chatData.value.length > 0) {
      let key = chatData.value[0].key;
      if (key === 'prologue') {
        chatData.value[0] = { ...data };
        return;
      }
    }
    chatData.value.unshift({ ...data });
  };
  const updateChatSome = (uuid, index, data) => {
    chatData.value[index] = { ...chatData.value[index], ...data };
  };
  const updateChatFail = (uuid, data) => {
    const index = chatData.value.length - 1
    const oldChat = chatData.value[index];
    updateChat(uuid.value, chatData.value.length - 1, {
      ...oldChat,
      // dateTime: new Date().toLocaleString(),
      // content: data,
      inversion: 'ai',
      error: true,
      errorMsg: data,
      loading: true,
      conversationOptions: null,
      requestOptions: null,
      eventType: "message",
    });
    scrollToBottomIfAuto();
  };

  /**
   * 清空会话
   * @param id
   */

  // 停止响应
  const handleStop = () => {
    console.log('ai 聊天：：：---停止响应, 当前loading:', loading.value, ', 调用栈:', new Error().stack?.split('\n').slice(1,4).join(' <- '));
    if (loading.value) {
      loading.value = false;
    }
    unifiedChatState.generating = false;
    if (chatData.value.length > 0) {
      updateChatSome(uuid, chatData.value.length - 1, { loading: false });
    }
  };

  handleStop();

  const knowList = ref<Recordable[]>([])

  /**
   * 停止消息
   */
  function handleStopChat() {
    //update-begin---author:wangshuai---date:2025-06-03---for:【issues/8338】AI应用聊天回复stop无效，仍会继续输出回复---
    const currentRequestId = requestId.value
    if(currentRequestId){
      try{
        //调用后端接口停止响应
        defHttp.get({
          url: '/airag/chat/stop/' + currentRequestId,
        },{ isTransformResponse: false });
      } finally {
        handleStop();
        localStorage.removeItem('chat_requestId_' + uuid.value);
      }
      //update-end---author:wangshuai---date:2025-06-03---for:【issues/8338】AI应用聊天回复stop无效，仍会继续输出回复---
    } else {
      localStorage.removeItem('chat_requestId_' + uuid.value);
    }
  }

  /**
   * 读取文本
   * @param message
   * @param options
   */
  async function sendMessage(message, options, routeExtras?: { routeCode?: string; routeArgs?: Record<string, any> }) {
    currentToolTag.value = '';
    thinkingToolDisplayNames.clear();
    activeThinkingIndex.value = -1;
    let param = {};
    if (!props.type && props.type != 'view') {
      param = {
        content: message,
        images: uploadUrlList.value?uploadUrlList.value:[],
        files: fileUrlList.value ? fileUrlList.value : [],
        topicId: topicId.value,
        app: appData.value,
        responseMode: 'streaming',
        // 添加对话设置参数（调试模式也需要）
        flowInputs: props.conversationSettings || {},
        // 添加网络搜索参数
        enableSearch: enableSearch.value,
        // 思考强度（off/low/medium/high），与报告助手共用
        thoughtLevel: thoughtLevel.value,
        enableThink: thoughtLevel.value !== 'off',
        // 添加绘画参数
        enableDraw: enableDraw.value,
        drawModelId: enableDraw.value ? drawModelId.value : '',
        // 助手页 / chatSimple 应用：透传页面选中的模型；未选则后端走默认或应用配置
        modelId: showModelSwitch.value ? selectedModelId.value || '' : '',
        // 通用智能体路由上下文：当前页面路径与页面业务上下文（可选，旧后端忽略）
        pagePath: route?.path || '',
        pageContext: buildPageContext(),
        // 结构化路由动作（澄清选项/大纲确认）
        routeCode: routeExtras?.routeCode || undefined,
        routeArgs: routeExtras?.routeArgs || undefined,
        // 添加消息类型 portal 门户
        sessionType: props.sessionType || ''
      };
    }else{
      param = {
        content: message,
        topicId: usingContext.value?topicId.value:'',
        images: uploadUrlList.value?uploadUrlList.value:[],
        files: fileUrlList.value ? fileUrlList.value : [],
        appId: appData.value.id,
        shareToken: appData.value.shareToken,
        responseMode: 'streaming',
        conversationId: uuid.value === "1002"?'':uuid.value,
        // 添加对话设置参数
        flowInputs: props.conversationSettings || {},
        // 添加网络搜索参数
        enableSearch: enableSearch.value,
        // 思考强度（off/low/medium/high），与报告助手共用
        thoughtLevel: thoughtLevel.value,
        enableThink: thoughtLevel.value !== 'off',
        // 添加绘画参数
        enableDraw: enableDraw.value,
        drawModelId: enableDraw.value ? drawModelId.value : '',
        // 助手页 / chatSimple 应用：透传页面选中的模型；未选则后端走默认或应用配置
        modelId: showModelSwitch.value ? selectedModelId.value || '' : '',
        // 通用智能体路由上下文：当前页面路径与页面业务上下文（可选，旧后端忽略）
        pagePath: route?.path || '',
        pageContext: buildPageContext(),
        // 结构化路由动作（澄清选项/大纲确认）
        routeCode: routeExtras?.routeCode || undefined,
        routeArgs: routeExtras?.routeArgs || undefined,
        // 添加消息类型 portal 门户
        sessionType: props.sessionType || ''
      };

      if(headerTitle.value == '新建聊天'){
        headerTitle.value = message.length>10?truncateString(message,10):message
      }

      emit("reload-message-title",message.length>10?truncateString(message,10):message)
    }

    uploadUrlList.value = [];
    fileInfoList.value = [];
    fileUrlList.value = [];
    fileList.value = [];
    knowList.value = [];
    options.message = message;
    const readableStream = await defHttp.post(
      {
        url: props.url,
        params: param,
        adapter: 'fetch',
        responseType: 'stream',
        timeout: 60 * 60 * 1000,
      },
      {
        isTransformResponse: false,
      }
    ).catch((e)=>{
      //update-begin---author:wangshuai---date:2025-04-28---for:【QQYUN-12297】【AI】聊天，超时以后提示---
      if(e.code === 'ETIMEDOUT'){
        updateChatFail(uuid, "当前用户较多，排队中，请稍候再次重试！");
        handleStop();
        return;
      }else{
        updateChatFail(uuid, "服务器错误，请稍后重试！");
        handleStop();
        return;
      }
      console.error(e)
      //update-end---author:wangshuai---date:2025-04-28---for:【QQYUN-12297】【AI】聊天，超时以后提示---
    });
    if (!readableStream) {
      handleStop();
      return;
    }
    try {
      await renderChatByResult(readableStream, options);
    } finally {
      // 流结束但未收到 MESSAGE_END 时也释放 loading / 生成中状态
      if (loading.value) {
        handleStop();
      }
    }
  }
  // 是否使用上下文：按钮可能在历史面板中，这里只向上抛事件，由父组件切换并提示
  const handleUsingContext = () => {
    emit('toggle-using-context');
  };

  /**
   * 提示
   * @param value
   */
  function messageTip(value) {
    message.warning(value);
  }

  /**
   * 判断消息是否为工具执行记录，避免底层协议数据混入思考文本。
   */
  function isToolExecPayload(value: unknown): boolean {
    if (typeof value !== 'string') {
      return false;
    }
    const text = value.trim();
    if (text.includes('<jeecg-tool-exec')) {
      return true;
    }
    if (!text.startsWith('{') || !text.endsWith('}')) {
      return false;
    }
    try {
      const record = JSON.parse(text);
      return !!record && typeof record === 'object' && !Array.isArray(record)
        && typeof record.name === 'string'
        && Object.prototype.hasOwnProperty.call(record, 'input')
        && Object.prototype.hasOwnProperty.call(record, 'output')
        && Object.prototype.hasOwnProperty.call(record, 'loading');
    } catch (error) {
      return false;
    }
  }

  /**
   * 渲染文本
   * @param item
   * @param conversationId
   * @param text
   * @param options
   */
  async function renderText(item,conversationId,text,options) {
    let returnText = "";
    if (item.event == 'MESSAGE' || item.event == 'THINKING' || item.event == 'THINKING_END') {
      let message = item.data?.message ?? "";
      // 工具结果已有专用事件处理，思考中不应作为普通消息打断当前思考状态
      // update-begin--author:wangshuai---date:20260813---for：【LHZP-1601】【AI应用】有时候思考结束还会重新思考，一直思考到思考结束好几轮
      if (isThinking.value && isToolExecPayload(message)) {
      // update-end--author:wangshuai---date:20260813---for：【LHZP-1601】【AI应用】有时候思考结束还会重新思考，一直思考到思考结束好几轮
        return { returnText: text, conversationId };
      }
      let messageText = "";
      //update-begin---author:wangshuai---date:2025-04-24---for:应该先判断是否包含card---
      if(message && message.indexOf("::card::") !== -1){
        messageText = message;
      } else if(message && message.indexOf("::cardConfig::") !== -1) {
        messageText = message;
      } else {
        text = text + message;
        if (item.event == 'THINKING') {
          text = replaceThinkingToolNames(text);
        }
        messageText = text;
        returnText = text;
      }
      //update-end---author:wangshuai---date:2025-04-24---for:应该先判断是否包含card---
      // 从消息中获取 requestId
      if (item.requestId) {
        requestId.value = item.requestId;
      }
      if(item.event == 'THINKING'){
        isThinking.value = true;
      }
      if(item.event == 'MESSAGE' && isThinking.value){
        updateChatSome(uuid.value, chatData.value.length - 1, { loading: false, eventType: 'thinking_end' });
        text = item.data.message;
        returnText = item.data.message;
        //发送用户消息
        addChat(uuid.value, {
          dateTime: new Date().toLocaleString(),
          content: item.data.message,
          images:uploadUrlList.value?uploadUrlList.value:[],
          files: fileUrlList.value ? fileUrlList.value : [],
          inversion: 'ai',
          error: false,
          conversationOptions: null,
          requestOptions: { prompt: message, options: null },
          eventType: 'message',
          showAvatar: 'no'
        });
        isThinking.value = false;
        return { returnText, conversationId };
      }
      //更新聊天信息
      const chatIndex = chatData.value.length - 1;
      const currentChat = chatData.value[chatIndex];
      updateChat(uuid.value, chatIndex, {
        dateTime: new Date().toLocaleString(),
        content: messageText,
        inversion: 'ai',
        error: false,
        loading: true,
        conversationOptions: { conversationId: conversationId, parentMessageId: topicId.value },
        requestOptions: { prompt: message, options: { ...options } },
        referenceKnowledge: knowList.value,
        eventType: item.event.toLowerCase(),
        //update-begin---author:wangshuai---date:20260827---for：【LHZP-1614】【AI】思考过程不显示工具调用---
        currentToolTag: currentChat?.currentToolTag,
        thinkingToolTags: currentChat?.thinkingToolTags,
        //update-end---author:wangshuai---date:20260827---for：【LHZP-1614】【AI】思考过程不显示工具调用---
        reportProgress: currentChat?.reportProgress,
        reportOutline: currentChat?.reportOutline,
        reportSources: currentChat?.reportSources,
      });
      if (item.event == 'THINKING') {
        activeThinkingIndex.value = chatIndex;
      }
    }
    if(item.event == 'INIT_REQUEST_ID'){
      if (item.requestId && props.url != "/airag/app/debug") {
        requestId.value = item.requestId;
        if (item.conversationId && item.conversationId !== uuid.value) {
          uuid.value = item.conversationId;
          unifiedChatState.conversationId = item.conversationId;
          emit('conversation-change', item.conversationId);
        }
        localStorage.setItem('chat_requestId_' + uuid.value, JSON.stringify({ requestId: item.requestId, message: options.message }));
      }
    }
    if (item.event == 'MESSAGE_END') {
      topicId.value = item.topicId;
      if (item.conversationId) {
        conversationId = item.conversationId;
        uuid.value = item.conversationId;
        unifiedChatState.conversationId = item.conversationId;
        emit('conversation-change', item.conversationId);
      }
      //记录本轮 token 用量（后端在 MESSAGE_END 携带；报告长任务可能携带累计快照）
      if (item.data && item.data.calls !== undefined) {
        applyUsageSnapshot(item.data);
      } else {
        recordUsage(item.data);
      }
      localStorage.removeItem('chat_requestId_' + uuid.value);
      handleStop();
    }
    if (item.event == 'FLOW_FINISHED') {
      //update-begin---author:wangshuai---date:2025-03-07---for:【QQYUN-11457】聊天调用流程，执行失败了但是没提示---
      if(item.data && !item.data.success){
        updateChatFail(uuid, item.data.message?item.data.message:'请求出错，请稍后重试！');
        localStorage.removeItem('chat_requestId_' + uuid.value);
        handleStop();
        return "";
      }
      //update-end---author:wangshuai---date:2025-03-07---for:【QQYUN-11457】聊天调用流程，执行失败了但是没提示---
      // update-begin--author:liaozhiyang---date:20260831---for:【LHZP-2020】新增图像生成节点（流程结束后按 outputTypes 和 outputValues 渲染图片）
      const flowOutputSegments = buildFlowOutputSegments(item.data);
      if (flowOutputSegments.some((segment) => segment.type === 'image')) {
        updateChatSome(uuid.value, chatData.value.length - 1, {
          content: item.data?.outputs ?? '',
          flowOutputSegments,
          images: [],
          retrievalText: '',
          loading: false,
        });
        await scrollToBottomIfAuto();
      } else if (item.data?.type === 'Image') {
        const imageUrl = item.data.outputs;
        if (imageUrl) {
          updateChatSome(uuid.value, chatData.value.length - 1, {
            content: '',
            images: [imageUrl],
            retrievalText: '',
            loading: false,
          });
          await scrollToBottomIfAuto();
        }
      }
      // update-end--author:liaozhiyang---date:20260831---for:【LHZP-2020】新增图像生成节点（流程结束后按 outputTypes 和 outputValues 渲染图片）
      topicId.value = item.topicId;
      conversationId = item.conversationId;
      uuid.value = item.conversationId;
      requestId.value = item.requestId;
      localStorage.removeItem('chat_requestId_' + uuid.value);
      handleStop();
    }
    if (item.event == 'ERROR') {
      emitReportEvent({ type: 'error', payload: item.data || {} });
      updateChatFail(uuid, item.data?.message?item.data.message:'请求出错，请稍后重试！');
      localStorage.removeItem('chat_requestId_' + uuid.value);
      handleStop();
      return "";
    }

    //update-begin---author:zcode---date:20261219---for:【对话融合】统一报告 SSE 事件渲染与联动-----------
    if (item.event == 'REPORT_PROGRESS') {
      applyReportProgressEvent(item.data);
      return { returnText: text, conversationId };
    }
    if (item.event == 'REPORT_GRAPH') {
      emitReportEvent({ type: 'graph', payload: item.data || {} });
      return { returnText: text, conversationId };
    }
    if (item.event == 'REPORT_OUTLINE') {
      const data = item.data || {};
      emitReportEvent({ type: 'outline', payload: data });
      updateLastAssistant({ reportOutline: data });
      scrollToBottomIfAuto();
      return { returnText: text, conversationId };
    }
    if (item.event == 'REPORT_WATERSHED') {
      const data = item.data || {};
      if ((data.lybm && data.lybm !== unifiedChatState.lybm)
        || (data.reportId && data.reportId !== unifiedChatState.reportId)) {
        // 切换流域/资料报告任务后旧批次失效，由工作台按新上下文解析当前有效批次
        unifiedChatState.batchNo = '';
      }
      applyReportContext({
        lybm: data.lybm,
        lymc: data.lymc,
        batchNo: data.batchNo,
        reportId: data.reportId,
        reportName: data.reportName,
        reportMode: data.reportMode,
        activeBatchNo: data.activeBatchNo,
      });
      if (data.reportMode === 'material' && !data.lybm) {
        unifiedChatState.lybm = '';
        unifiedChatState.lymc = '';
      }
      emitReportEvent({ type: 'watershed', payload: data });
      return { returnText: text, conversationId };
    }
    if (item.event == 'REPORT_REFRESH') {
      const data = item.data || {};
      if (data.batchNo) {
        unifiedChatState.batchNo = data.batchNo;
      }
      if (data.reportId || data.reportName || data.reportMode) {
        applyReportContext({
          reportId: data.reportId,
          reportName: data.reportName,
          reportMode: data.reportMode,
          batchNo: data.batchNo,
        });
      }
      emitReportEvent({ type: 'refresh', payload: data });
      return { returnText: text, conversationId };
    }
    if (item.event == 'REPORT_DOWNLOAD') {
      triggerReportDownload(item.data || {});
      return { returnText: text, conversationId };
    }
    if (item.event == 'REPORT_MATERIAL_ANALYSIS') {
      emitReportEvent({ type: 'materialAnalysis', payload: item.data || {} });
      return { returnText: text, conversationId };
    }
    if (item.event == 'REPORT_KB_SOURCES') {
      const data = item.data || {};
      if (Array.isArray(data.sources) && data.sources.length) {
        updateLastAssistant({ reportSources: data.sources });
      }
      return { returnText: text, conversationId };
    }
    if (item.event == 'USAGE') {
      applyUsageSnapshot(item.data);
      return { returnText: text, conversationId };
    }
    if (item.event == 'AGENT_ACTION') {
      const data = item.data || {};
      if (data.conversationId) {
        unifiedChatState.conversationId = data.conversationId;
      }
      applyReportContext({
        batchNo: data.batchNo,
        lybm: data.lybm,
        lymc: data.lymc,
        reportId: data.reportId,
        reportName: data.reportName,
        reportMode: data.reportMode,
        activeBatchNo: data.activeBatchNo,
      });
      emit('agent-action', data);
      return { returnText: text, conversationId };
    }
    //update-end---author:zcode---date:20261219---for:【对话融合】统一报告 SSE 事件渲染与联动-----------

    //update-begin---author:zcode---date:20261219---for:【通用智能体】渲染澄清事件与可点选项-----------
    if (item.event == 'CLARIFY') {
      const data = item.data || {};
      const question = data.question || '';
      const options = Array.isArray(data.options) ? data.options : [];
      const chatIndex = chatData.value.length - 1;
      const current = chatData.value[chatIndex] || {};
      updateChatSome(uuid.value, chatIndex, {
        content: question || current.content || '',
        clarifyOptions: options,
        loading: false,
        inversion: 'ai',
        eventType: 'message',
      });
      scrollToBottomIfAuto();
      return { returnText: text, conversationId };
    }
    //update-end---author:zcode---date:20261219---for:【通用智能体】渲染澄清事件与可点选项-----------

    //update-begin---author:wangshuai---date:20260827---for：【LHZP-1614】【AI】思考过程不显示工具调用---
    // 工具调用开始
    if (item.event == 'TOOL_EXEC_BEFORE') {
      const toolTag = item.data?.message ?? '';
      if (!updateThinkingTool(toolTag, false)) {
        currentToolTag.value = toolTag;
      }
    }

    // 工具调用结束
    if (item.event == 'TOOL_EXEC_DONE') {
      const toolTag = item.data?.message ?? '';
      if (!updateThinkingTool(toolTag, true)) {
        currentToolTag.value = '';
      }
      //update-begin---author:zcode---date:20261219---for:【通用智能体】动作类工具（打开页面、生成报告）执行成功后通知外层跳转---
      emitAgentAction(toolTag);
      //update-end---author:zcode---date:20261219---for:【通用智能体】动作类工具（打开页面、生成报告）执行成功后通知外层跳转---
    }
    //update-end---author:wangshuai---date:20260827---for：【LHZP-1614】【AI】思考过程不显示工具调用---

    //update-begin---author:wangshuai---date:2025-03-21---for:【QQYUN-11495】【AI】实时展示当前思考进度---
    if(item.event === "NODE_STARTED"){   
      if(!item.data || item.data.type !== 'end'){
        let aiText = "";
        if(item.data.type === 'llm' || item.data.type === 'reply'){
          aiText = "正在构建响应内容";
        }
        if(item.data.type === 'knowledge'){
          aiText = "正在对知识库进行深度检索";
        }
        if(item.data.type === 'classifier'){
          aiText = "正在分类";
        }
        if(item.data.type === 'code'){
          aiText = "正在实施代码运行操作";
        }
        if(item.data.type === 'subflow'){
          aiText = "正在运行子流程";
        }
        if(item.data.type === 'enhanceJava'){
          aiText = "正在执行java增强";
        }
        if(item.data.type === 'http'){
          aiText = "正在发送http请求";
        }
        if (item.data.type === 'imageGen') {
          aiText = "正在生成图片中";
        }
        if(!text){
          //更新聊天信息
          updateChat(uuid.value, chatData.value.length - 1, {
            dateTime: new Date().toLocaleString(),
            retrievalText: aiText,
            text:"",
            inversion: 'ai',
            error: false,
            loading: true,
            conversationOptions: null,
            requestOptions: { prompt: message, options: { ...options } },
            referenceKnowledge: knowList.value,
            eventType: 'message',
          });
        }
      }
    }
    //update-end---author:wangshuai---date:2025-03-21---for:【QQYUN-11495】【AI】实时展示当前思考进度---
    else if (item.event === 'NODE_FINISHED') {
      if(!item.data || item.data.type !== 'end'){
        if(item.data.type === 'knowledge'){
          const id = item.data.id;
          const data = item.data.outputs[id + ".documents"]
          knowList.value = data
          //更新聊天信息
          updateChatSome(uuid.value, chatData.value.length - 1, {referenceKnowledge: knowList.value})
        }
      }
    }
    if(!returnText && item.event !== 'NODE_FINISHED'){
      returnText = text;
    }
    return { returnText, conversationId };
  }

  //上传文件列表集合
  const uploadUrlList = ref<any>([]);
  //文件集合
  const fileInfoList = ref<any>([]);

  /**
   * 文件上传回调事件
   * @param info
   */
  function handleChange(info) {
    let { fileList, file } = info;
    fileInfoList.value = fileList;
    if (file.status === 'error' || (file.response && file.response.code == 500)) {
      message.error(file.response?.message || `${file.name} 上传失败,请查看服务端日志`);
      return;
    }
    if (file.status === 'done') {
      uploadUrlList.value.push(file.response.message);
    }
  }

  /**
   * 获取图片地址
   *
   * @param url
   */
  function getImage(url) {
    return getFileAccessHttpUrl(url);
  }

  /**
   * 上传前事件
   */
  function beforeUpload(file) {
    var fileType = file.type;
    if (fileType === 'image') {
      if (fileType.indexOf('image') < 0) {
        message.warning('请上传图片');
        return false;
      }
    }
    if(uploadUrlList.value && uploadUrlList.value.length > 2){
      message.warning("最多只能上传三张！");
      return false;
    }
    return true;
  }

  /**
   * 删除图片
   */
  function deleteImage(index) {
    uploadUrlList.value.splice(index,1);
    fileInfoList.value.splice(index,1);
  }

  /**
   * 图片预览
   * @param url
   */
  function handlePreview(url){
    const onImgLoad = ({ index, url, dom }) => {
      console.log(`第${index + 1}张图片已加载，URL为：${url}`, dom);
    };
    let imageList = [getImage(url)];
    createImgPreview({ imageList: imageList, defaultWidth: 700, rememberState: true, onImgLoad });
  }

  /**
   * 截取字符串
   * @param str
   * @param maxLength
   */
  function truncateString(str, maxLength) {
    if (str.length <= maxLength){
      return str;
    }
    let chineseCount = 0;
    let englishCount = 0;
    let digitCount = 0;
    let result = '';
    for (let i = 0; i < str.length; i++) {
      const char = str[i];
      if (/[\u4e00-\u9fa5]/.test(char)) { // 判断是否为汉字
        chineseCount++;
      } else if (/[a-zA-Z]/.test(char)) { // 判断是否为英文字母
        englishCount++;
      } else if (/\d/.test(char)) { // 判断是否为数字
        digitCount++;
      }
      if (chineseCount + englishCount / 2 + digitCount / 2 > maxLength) {
        break;
      }
      result += char;
    }

    return result;
  }

  /**
   * 粘贴事件
   * @param event
   */
  function paste(event) {
    if(uploadUrlList.value && uploadUrlList.value.length > 2){
      message.warning("最多只能上传三张！");
      return;
    }
    const items = (event.clipboardData || window.clipboardData).items;
    if (!items || items.length === 0){
      //说明浏览器不支持复制图片
      message.error('当前浏览器不支持本地打开图片！');
      return;
    }
    let image = null;
    for (let i = 0; i < items.length; i++) {
      if (items[i].type.indexOf('image') !== -1) {
        image = items[i].getAsFile();
        handleUploadImage(image);
        break;
      }
    }
  }

  /**
   * 粘贴图片
   * @param image
   */
  async function handleUploadImage(image) {
    const isReturn = (fileInfo) => {
      try {
        if (fileInfo.code === 0) {
          let { message } = fileInfo;
          uploadUrlList.value.push(message);
          fileInfoList.value.push(image);
        } else if (fileInfo.code === 500 || fileInfo.code === 510) {
          message.error(fileInfo.message || `${image.name} 导入失败`);
        }
      } catch (error) {
        console.log('导入的数据异常', error);
        message.error(`${image.name} 导入失败`);
      }
    };
    // 与 a-upload 一致：匿名上传携带 appId + shareToken
    let uploadApi = '/airag/chat/upload';
    const appId = appData.value?.id;
    if (appId) {
      const params = new URLSearchParams();
      params.set('appId', appId);
      if (appData.value?.shareToken) {
        params.set('shareToken', appData.value.shareToken);
      }
      uploadApi = `${uploadApi}?${params.toString()}`;
    }
    await defHttp.uploadFile({ url: uploadApi }, { file: image }, { success: isReturn });
  }

  /**
   * 渲染返回来的结果
   * @param readableStream
   * @param options
   */
  async function renderChatByResult(readableStream, options) {
    const reader = readableStream.getReader();
    const decoder = new TextDecoder('UTF-8');
    let conversationId = '';
    let buffer = '';
    let text = ''; // 按 SSE 协议分割消息
    while (true) {
      const { done, value } = await reader.read();
      if (done) {
        break;
      }
      //update-begin---author:wangshuai---date:2025-03-12---for:【QQYUN-11555】聊天时要流式显示消息---
      let result = decoder.decode(value, { stream: true });
      buffer += result;
      // 按SSE协议用 \n\n 分割完整事件，最后一个元素可能不完整需保留在buffer中
      const parts = buffer.split('\n\n');
      buffer = parts.pop() || '';
      for (let part of parts) {
        if (!part || !part.trim()) {
          continue;
        }
        let content = part.startsWith('data:') ? part.replace('data:', '').trim() : part.trim();
        if (!content) {
          continue;
        }
        //update-begin---author:wangshuai---date:2025-03-13---for:【QQYUN-11572】发布到线上不能实时动态，内容不能加载出来，得刷新才能看到全部回答---
        try {
          if(content.indexOf(":::card:::") !== -1){
            content = content.replace(/\s+/g, '');
          }
          let parse = JSON.parse(content);
          await renderText(parse, conversationId, text, options).then((res) => {
            text = res.returnText;
            conversationId = res.conversationId;
          });
        } catch (error) {
          console.log('JSON解析失败, content长度:', content.length, ', error:', error);
        }
        //update-end---author:wangshuai---date:2025-03-13---for:【QQYUN-11572】发布到线上不能实时动态，内容不能加载出来，得刷新才能看到全部回答---
      }
      //update-end---author:wangshuai---date:2025-03-12---for:【QQYUN-11555】聊天时要流式显示消息---
    }
    //update-begin---author:scott ---date:20260721  for：【issues/9787】兼容非SSE错误响应，避免错误文案滞留在buffer-----------
    buffer += decoder.decode();
    if (buffer.trim()) {
      let content = buffer.startsWith('data:') ? buffer.replace('data:', '').trim() : buffer.trim();
      try {
        const payload = JSON.parse(content);
        const errorMessage = getChatErrorMessage(payload);
        if (errorMessage) {
          updateChatFail(uuid, errorMessage);
          localStorage.removeItem('chat_requestId_' + uuid.value);
          handleStop();
        } else {
          const result = await renderText(payload, conversationId, text, options);
          text = result.returnText;
          conversationId = result.conversationId;
        }
      } catch (error) {
        console.log('JSON解析失败, content长度:', content.length, ', error:', error);
      }
    }
    //update-end---author:scott ---date:20260721  for：【issues/9787】兼容非SSE错误响应，避免错误文案滞留在buffer-----------
    //update-begin---author:wangshuai---date:2025-11-05---for: 如果是断线重连并且文本为空，需要移出前面两条会话---
    if(!text && isReConnect && chatData.value.length >1){
      //如果是断线重连的情况下，流结果为空时，移除占位的AI消息，避免空结果也新增聊天记录
      const lastMsg = chatData.value[chatData.value.length - 1];
      if (lastMsg && lastMsg.inversion === 'ai' && lastMsg.content === '请稍后') {
        chatData.value.splice(chatData.value.length - 1, 1);
        chatData.value.splice(chatData.value.length - 1, 1);
      }
    //update-end---author:wangshuai---date:2025-11-05---for: 如果是断线重连并且文本为空，需要移出前面两条会话---
      localStorage.removeItem('chat_requestId_' + uuid.value);
      loading.value = false;
    }
  }

  /**
   * ai重连
   */
  async function aiReConnection() {
    //查询requestId
    let chat = localStorage.getItem("chat_requestId_" + uuid.value);
    if(chat) {
      let array = JSON.parse(chat);
      let message = array.message;
      let requestId = array.requestId;
      const result = await defHttp.get({ url: '/airag/chat/receive/' + requestId ,
        adapter: 'fetch',
        responseType: 'stream',
        timeout: 60 * 60 * 1000
      }, { isTransformResponse: false }).catch(async (err)=>{
        loading.value = false;
        localStorage.removeItem('chat_requestId_' + uuid.value);
      });
      if(result && message){
        loading.value = true;
        isReConnect.value = true;
        //发送用户消息
        addChat(uuid.value, {
          dateTime: new Date().toLocaleString(),
          content: message,
          images:uploadUrlList.value?uploadUrlList.value:[],
          inversion: 'user',
          error: false,
          conversationOptions: null,
          requestOptions: { prompt: message, options: null },
          eventType: 'message',
        });
        let options: any = {};
        const lastContext = conversationList.value[conversationList.value.length - 1]?.conversationOptions;
        if (lastContext && usingContext.value) {
          options = { ...lastContext };
        }
        //添加ai消息
        addChat(uuid.value, {
          dateTime: new Date().toLocaleString(),
          content: '请稍后',
          loading: false,
          inversion: 'ai',
          error: false,
          conversationOptions: null,
          requestOptions: { prompt: message, options: { ...options } },
          referenceKnowledge: [],
          eventType: 'message',
        });
        options.message = message;
        scrollToBottom();
        //流式输出
        await renderChatByResult(result,options);
      } else {
        loading.value = false;
        localStorage.removeItem('chat_requestId_' + uuid.value);
        isReConnect.value = false;
      }
    } else {
      isReConnect.value = false;
    }
  }

  //监听开场白
  watch(
    () => props.prologue,
    (val) => {
      try {
        if (val) {
          topChat(val);
        }
      } catch (e) {}
    }
  );

  //监听开场白预制问题
  watch(
    () => props.presetQuestion,
    (val) => {
      topChat(props.prologue);
    }
  );

  //监听应用信息
  watch(
    () => props.formState,
    (val) => {
      try {
        if (val) {
          appData.value = val;
          // 检查模型是否支持网络搜索
          checkModelProvider();
          if (showModelSwitch.value) {
            initSelectedModel();
            loadModelOptions();
          }
        }
      } catch (e) {}
    },
    { deep: true, immediate: true }
  );

  // 编辑对话设置
  function handleEditSettings() {
    emit('edit-settings');
  }

  function resolveModelCacheKey() {
    const id = appData.value?.id;
    return id ? `${MODEL_CACHE_KEY}_${id}` : MODEL_CACHE_KEY;
  }

  /** 优先读本应用缓存，否则回落到应用配置模型 */
  function initSelectedModel() {
    // 统一会话里已保存模型选择时以会话为准（含空串=默认模型），不被本机缓存覆盖
    if (props.sessionMeta && Object.prototype.hasOwnProperty.call(props.sessionMeta, 'modelId')) {
      selectedModelId.value = props.sessionMeta.modelId || undefined;
      return;
    }
    const cached = localStorage.getItem(resolveModelCacheKey());
    if (cached) {
      selectedModelId.value = cached;
      return;
    }
    if (appData.value?.modelId) {
      selectedModelId.value = appData.value.modelId;
      return;
    }
    selectedModelId.value = undefined;
  }

  /**
   * 加载已激活的语言模型（助手页 / chatSimple 应用模型切换下拉）
   */
  async function loadModelOptions() {
    modelLoading.value = true;
    try {
      const list = await defHttp.get({ url: '/sh/report/agent/models' });
      modelOptions.value = Array.isArray(list) ? list : [];
      // 本地缓存的模型已被删除或未激活时清空选择
      if (selectedModelId.value && !modelOptions.value.some((m) => m.id === selectedModelId.value)) {
        selectedModelId.value = undefined;
        localStorage.removeItem(resolveModelCacheKey());
      }
    } catch (e) {
      modelOptions.value = [];
    } finally {
      modelLoading.value = false;
    }
  }

  /**
   * 切换模型后本地持久化（空=助手页恢复系统默认 / 应用页恢复应用配置）
   */
  function handleModelChange(val) {
    const key = resolveModelCacheKey();
    if (val) {
      localStorage.setItem(key, val);
    } else {
      localStorage.removeItem(key);
    }
    const label = modelOptions.value.find((m) => m.id === val)?.name || '';
    unifiedChatState.modelId = val || '';
    unifiedChatState.modelLabel = label;
    persistConversationSettings({ modelId: val || '', modelLabel: label, thoughtLevel: thoughtLevel.value });
  }

  /** 合并面板中点击模型行：更新选中值并持久化（传 undefined 表示恢复默认/应用配置模型） */
  function handleModelSelect(val?: string) {
    const next = val || undefined;
    if (next === selectedModelId.value) {
      return;
    }
    selectedModelId.value = next;
    handleModelChange(next);
  }

  // 切换网络搜索
  function toggleWebSearch() {
    enableSearch.value = !enableSearch.value;
    if (enableSearch.value) {
      message.success("已开启联网搜索");
    } else {
      message.info("已关闭联网搜索");
    }
  }

  // 检查模型是否支持网络搜索（从appData.metadata.modelInfo中获取）
  function checkModelProvider() {
    if (appData.value && appData.value.metadata) {
      try {
        const metadata = typeof appData.value.metadata === 'string' 
          ? JSON.parse(appData.value.metadata) 
          : appData.value.metadata;

        //是否显示绘图工具
        showDraw.value = metadata.izDraw === '1';
        // 绘画能力仅控制按钮是否显示，未明确配置时不默认进入图片生成模式
        enableDraw.value = metadata.defaultSelect === '1';
        
        drawModelId.value = metadata.drawModelId;

        if (metadata && metadata.modelInfo) {
          modelProvider.value = metadata.modelInfo.provider || '';
          modelName.value = metadata.modelInfo.modelName || '';
          showThink.value = modelName.value === 'deepseek-reasoner';
        } else {
          showThink.value = false;
        }
      } catch (e) {
        console.error('解析模型信息失败', e);
        showThink.value = false;
        enableDraw.value = false;
      }
    } else {
      showThink.value = false;
      showDraw.value = false;
      enableDraw.value = false;
    }
  }

  /**
   * 生成图片
   */
  function handleGenerateImage() {
    enableDraw.value = !enableDraw.value;
    if (enableDraw.value) {
      message.success("已开启生成图片");
    } else {
      message.info("已关闭生成图片");
    }
  }

  //================================================== begin 【QQYUN-14261】AI助手，支持多模态能力- 文档 ====================================
  /**
   * 通用文件上传前校验
   * 
   * @param file
   */
  function beforeUploadFile(file) {
    const fileName = file.name;
    const fileType = fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase();
    const allowFileTypes = ['txt', 'pdf', 'docx', 'doc', 'pptx', 'ppt', 'xlsx', 'xls', 'md'];
    if (allowFileTypes.indexOf(fileType) === -1) {
      message.warning('不支持该文件类型上传，请上传 txt, pdf, docx, doc, pptx, ppt, xlsx, xls, md 格式文件');
      return false;
    }
    return true;
  }

  /**
   * 文件上传（非图片）
   * @param info
   */
  function handleChangeFile(info) {
    let { file, fileList: newFileList } = info;
    fileList.value = newFileList;
    if (file.status === 'error' || (file.response && file.response.code == 500)) {
      message.error(file.response?.message || `${file.name} 上传失败,请查看服务端日志`);
      return;
    }
    fileUrlList.value = fileList.value
        .filter(item => item.status === 'done' && item.response)
        .map(item => item.response.message);
  }

  /**
   * 删除文件
   */
  function deleteFile(index) {
    fileList.value.splice(index, 1);
    fileUrlList.value = fileList.value
        .filter(item => item.status === 'done' && item.response)
        .map(item => item.response.message);
  }
  
  //================================================== end 【QQYUN-14261】AI助手，支持多模态能力- 文档 ====================================

  //update-begin---author:wangshuai---date:20260827---for：【LHZP-1614】【AI】思考中的工具名称翻译为流程名并显示工具调用---
  /**
   * 从工具标签中读取工具名称和展示名称。
   */
  function parseToolDisplayName(toolTag: string) {
    if (!toolTag || !toolTag.includes('<jeecg-tool-exec')) {
      return null;
    }
    try {
      const box = document.createElement('div');
      box.innerHTML = toolTag;
      const content = box.querySelector('jeecg-tool-exec > data')?.textContent?.trim();
      const record = content ? JSON.parse(content) : null;
      console.log(record);
      if (record?.name && record?.displayName) {
        return { name: record.name, displayName: record.displayName };
      }
    } catch (error) {
      return null;
    }
    return null;
  }

  //update-begin---author:zcode---date:20261219---for:【通用智能体】动作类工具（打开页面、生成报告）执行成功后向上发出 agent-action---
  /** 会触发页面动作的工具：打开页面 → navigate；生成山洪报告 → report（交给报告工作台） */
  const AGENT_ACTION_TOOLS: Record<string, 'navigate' | 'report'> = {
    open_page: 'navigate',
    generate_flood_report: 'report',
  };

  /**
   * 工具执行结束时，如果是动作类工具且执行成功，把工具返回的动作交给外层处理。
   * 失败或有歧义时不跳转，由模型根据工具返回的内容继续回答。
   */
  function emitAgentAction(toolTag: string) {
    if (!toolTag || !toolTag.includes('<jeecg-tool-exec')) {
      return;
    }
    try {
      const box = document.createElement('div');
      box.innerHTML = toolTag;
      const content = box.querySelector('jeecg-tool-exec > data')?.textContent?.trim();
      const record = content ? JSON.parse(content) : null;
      const actionType = AGENT_ACTION_TOOLS[record?.name];
      if (!actionType || record.hasError) {
        return;
      }
      const output = parseToolOutput(record.output);
      if (!output || output.ok !== true) {
        return;
      }
      if (actionType === 'navigate' && output.path) {
        emit('agent-action', { type: 'navigate', path: output.path, title: output.title });
      } else if (actionType === 'report' && output.lybm && output.message) {
        emit('agent-action', { type: 'report', lybm: output.lybm, lymc: output.lymc, message: output.message });
      }
    } catch (error) {
      // 工具结果不是约定的结构时忽略，不影响正常回复
    }
  }

  /** 工具结果可能是对象、JSON 文本，或被再编码一层的 JSON 文本 */
  function parseToolOutput(raw: unknown): Record<string, any> | null {
    let value = raw;
    for (let depth = 0; depth < 2 && typeof value === 'string'; depth++) {
      try {
        value = JSON.parse(value);
      } catch (error) {
        return null;
      }
    }
    return value && typeof value === 'object' ? (value as Record<string, any>) : null;
  }
  //update-end---author:zcode---date:20261219---for:【通用智能体】动作类工具（打开页面、生成报告）执行成功后向上发出 agent-action---

  /**
   * 隐藏思考文本中的工具技术名称。
   */
  function replaceThinkingToolNames(content: string) {
    let displayContent = content;
    thinkingToolDisplayNames.forEach((displayName, name) => {
      displayContent = displayContent
          .split(`${name} "${displayName}"`).join(displayName)
          .split(`${name} “${displayName}”`).join(displayName)
          .split(name).join(displayName);
    });
    return displayContent;
  }

  /**
   * 查找本轮最近一条思考消息。
   */
  function findThinkingMessageIndex() {
    const activeIndex = activeThinkingIndex.value;
    const activeMessage = chatData.value[activeIndex];
    if (activeMessage && (activeMessage.eventType === 'thinking' || activeMessage.eventType === 'thinking_end')) {
      return activeIndex;
    }
    return -1;
  }

  /**
   * 将工具状态保存到当前思考消息，避免回答生成后工具卡片消失。
   */
  function updateThinkingTool(toolTag: string, completed: boolean) {
    // 工具事件需要挂载到对应的思考消息上，不能直接使用最后一条聊天消息
    const index = findThinkingMessageIndex();
    const thinkingMessage = chatData.value[index];
    if (!thinkingMessage) {
      return false;
    }
    // 执行中保存当前工具标签；执行完成后清空运行状态
    const changes: Record<string, string> = {
      currentToolTag: completed ? '' : toolTag,
    };
    if (completed) {
      // 保存已完成的工具标签，保证回复结束后工具调用记录仍然显示
      changes.thinkingToolTags = `${thinkingMessage.thinkingToolTags || ''}${toolTag}\n\n`;
    }
    // 缓存后端返回的展示名，并将思考文本中的 flow_xxx 替换为流程名称
    const toolName = parseToolDisplayName(toolTag);
    if (toolName && typeof thinkingMessage.content === 'string') {
      thinkingToolDisplayNames.set(toolName.name, toolName.displayName);
      changes.content = replaceThinkingToolNames(thinkingMessage.content);
    }
    updateChatSome(uuid.value, index, changes);
    return true;
  }
  //update-end---author:wangshuai---date:20260827---for：【LHZP-1614】【AI】思考中的工具名称翻译为流程名并显示工具调用---

  //监听历史信息
  watch(
    () => props.historyData,
    (val) => {
      try {
        //update-begin---author:wangshuai---date:2025-03-06---for:【QQYUN-11384】浏览器打开应用开场白丢了---
        if (val && val.length > 0) {
          // update-begin--author:liaozhiyang---date:20260831---for:【LHZP-2020】新增图像生成节点（历史消息根据 content、outputTypes 和 outputValues 恢复图文结果）
          chatData.value = cloneDeep(val).map((item) => {
            const flowOutputSegments = buildFlowOutputSegments(item);
            return flowOutputSegments.some((segment) => segment.type === 'image') ? { ...item, flowOutputSegments } : item;
          });
          // update-end--author:liaozhiyang---date:20260831---for:【LHZP-2020】新增图像生成节点（历史消息根据 content、outputTypes 和 outputValues 恢复图文结果）
          if(chatData.value[0]){
            topicId.value = chatData.value[0].topicId
          }
        }else{
          chatData.value = [];
          headerTitle.value = props.chatTitle;
        }
        //update-begin---author:wangshuai---date:2025-11-18---for:【QQYUN-14049】【AI】没有开场白，就不展示预设问题了---
        if((props.prologue || props.presetQuestion) && props.chatTitle){
        //update-end---author:wangshuai---date:2025-11-18---for:【QQYUN-14049】【AI】没有开场白，就不展示预设问题了---
          topChat(props.prologue)
        }
        //ai回复重连
        aiReConnection();
      } catch (e) {
        console.log(e)
      }
      //update-end---author:wangshuai---date:2025-03-06---for:【QQYUN-11384】浏览器打开应用开场白丢了---
    },
    { deep: true, immediate: true }
  );

  //update-begin---author:zcode---date:20261219---for:【对话融合】会话级思考模式/模型/用量恢复----------
  function applySessionMetaToView(meta: any) {
    if (!meta || typeof meta !== 'object') {
      return;
    }
    if (meta.thoughtLevel) {
      thoughtLevel.value = normalizeThoughtLevel(meta.thoughtLevel);
      unifiedChatState.thoughtLevel = thoughtLevel.value;
    }
    if (meta.modelId !== undefined) {
      selectedModelId.value = meta.modelId || undefined;
    }
    if (meta.modelLabel !== undefined) {
      unifiedChatState.modelLabel = meta.modelLabel || '';
    }
    if (meta.usage && typeof meta.usage === 'object') {
      applyUsageSnapshot(meta.usage);
    }
    if (meta.reportContext) {
      applyReportContext(meta.reportContext);
    } else {
      applyReportContext({ batchNo: '', lybm: '', lymc: '', reportId: '', reportName: '', reportMode: '', activeBatchNo: '' });
      unifiedChatState.batchNo = '';
      unifiedChatState.activeBatchNo = '';
      unifiedChatState.lybm = '';
      unifiedChatState.lymc = '';
      unifiedChatState.reportId = '';
      unifiedChatState.reportName = '';
      unifiedChatState.reportMode = '';
    }
  }

  function applyUsageSnapshot(u: any) {
    if (!u || typeof u !== 'object') {
      return;
    }
    usageConvId.value = uuid.value || '';
    usageData.calls = Number(u.calls || 0);
    usageData.inputTokens = Number(u.inputTokens || 0);
    usageData.outputTokens = Number(u.outputTokens || 0);
    usageData.totalTokens = Number(u.totalTokens || 0);
    usageEstimated.value = !!u.estimated;
  }

  watch(
    () => props.sessionMeta,
    (val) => {
      applySessionMetaToView(val);
    },
    { deep: true, immediate: true }
  );

  watch(
    () => props.uuid,
    (val) => {
      if (val && val !== uuid.value) {
        uuid.value = val;
      }
    }
  );
  //update-end---author:zcode---date:20261219---for:【对话融合】会话级思考模式/模型/用量恢复----------

  onMounted(() => {
    // 语音输入：能力检测、ASR 状态探测、页面可见性监听
    voice.init();
    // 首屏/切换会话直接定位到底部，不播放长距离滚动动画
    scrollToBottom(false);
    uploadUrlList.value = [];
    fileInfoList.value = [];
    fileUrlList.value = [];
    fileList.value = [];
    // 检查模型是否支持网络搜索
    checkModelProvider();
    // 助手页 / chatSimple 应用加载可切换的已激活语言模型
    if (showModelSwitch.value) {
      initSelectedModel();
      loadModelOptions();
    }
    // 按输入框实际宽度切换紧凑工具栏，避免悬浮窗被拖窄后控件换行
    if (chatTextareaRef.value && typeof ResizeObserver !== 'undefined') {
      toolbarResizeObserver = new ResizeObserver(([entry]) => {
        compactToolbar.value = entry.contentRect.width < 620;
      });
      toolbarResizeObserver.observe(chatTextareaRef.value);
    }
  });
</script>

<style lang="less" scoped>
  .chatWrap {
    width: 100%;
    height: 100%;
    padding: 20px;
    .content {
      height: 100%;
      width: 100%;
      background: #fff;
      display: flex;
      flex-direction: column;
    }
  }
  .main {
    flex: 1;
    min-height: 0;
    .scrollArea {
      overflow-x: hidden;
      overflow-y: auto;
      height: 100%;
      // 滚动到顶/底时不再把滚动继续传递给外层页面
      overscroll-behavior: contain;

      // 长回复会按内容比例压缩滑块，此处仅增强聊天区滚动条的可见性，避免影响全局样式。
      &::-webkit-scrollbar {
        width: 10px;
      }

      &::-webkit-scrollbar-thumb {
        min-height: 48px;
        border-radius: 5px;
        background-color: rgba(144, 147, 153, 0.55);
      }

      &::-webkit-scrollbar-thumb:hover {
        background-color: rgba(96, 98, 102, 0.75);
      }
    }
    .chatContentArea {
      padding: 10px;
    }
    .agentGuideArea {
      padding: 4px 10px 18px;
      box-sizing: border-box;
    }
  }
  .emptyArea {
    display: flex;
    justify-content: center;
    align-items: center;
    color: #d4d4d4;
  }
  .stopArea {
    display: flex;
    justify-content: center;
    padding: 10px 0;
  }
  .footer {
    display: flex;
    flex-direction: column;
    padding: 6px 16px;
    .topArea {
      padding-left: 6%;
      margin-bottom: 6px;
    }
    .bottomArea {
      display: flex;
      align-items: center;

      .ant-input {
        padding-left: 12px;
      }
      .ant-input,
      .ant-btn {
        height: 36px;
      }
      textarea.ant-input {
        padding-top: 6px;
        padding-bottom: 6px;
      }
      .contextBtn {
        padding: 0;
        width: 40px;
        border-radius: 50%;
        display: flex;
        align-items: center;
        justify-content: center;
      }
      .contextBtn {
        color: #a8071a;
        &.enabled {
          color: @primary-color;
        }
        font-size: 18px;
      }
      .sendBtn {
        font-size: 12px;
        width: 100%;
        display: flex;
        padding: 4px 6px;
        align-items: center;
        &.enabled {
          color: #0a66ff !important;
        }
      }
      .webSearchBtn {
        border-radius: 8px;
        padding: 4px 8px;
        height: 30px;
        background-color: transparent;
        border: 1px solid transparent;
        color: #3d4353;
        transition: all .2s ease;
        :deep(.anticon){
          margin-right: 6px;
          color: #3d4353;
        }
        :deep(.anticon + span),
        :deep(span + .anticon) {
          margin-inline-start: 0;
        }
        &:hover{
          border-color: #d2d7e5;
          background-color: #f7f9fc;
        }
        &.enabled {
          background-color: rgba(10,102,255,0.08);
          border-color: #0a66ff;
          color: #0a66ff;
          box-shadow: none;
          font-weight: 500;
          :deep(.anticon) {
            color: #0a66ff !important;
          }
        }
      }
      .stopBtn {
        width: 32px;
        display: flex;
        justify-content: center;
        align-items: center;
        padding: 8px;
      }
    }
  }
  :deep(.chatgpt .markdown-body) {
    background-color: #f4f6f8;
  }
  :deep(.ant-message) {
    top: 50% !important;
  }
  .header-title{
    color: #101828;
    font-size: 16px;
    font-weight: 400;
    padding-bottom: 8px;
    margin-left: 20px;
    display: flex;
    justify-content: space-between;
    align-items: center;
    height: 30px;
    
    .title-content{
      display: flex;
      align-items: center;
      gap: 4px;
      overflow: hidden;
      
      > span{
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
      }
    }
    
    .header-actions{
      display: flex;
      align-items: center;
      gap: 8px;
      flex-shrink: 0;
    }
    
    .edit-btn{
      padding: 2px 4px;
      color: #999;
      flex-shrink: 0;
      height: 24px;
      
      &:hover{
        color: @primary-color;
      }
      
      :deep(.anticon){
        font-size: 16px;
      }
    }
    
    .header-advertisint{
      display:flex;
      margin-right: 20px;
      font-size: 12px;
    }
  }
  .chat-textarea{
    display: flex;
    align-items: center;
    width: 100%;
    border-radius: 15px;
    border-style: solid;
    border-width: 1px;
    flex-direction: column;
    transition: width 0.3s;
    border-color: #d2d7e5;
    .textarea-top{
      border-bottom: 1px solid #f0f0f5;
      padding: 12px 28px;
      width: 100%;
      display: flex;
      flex-wrap: wrap;
      gap: 10px;
      .top-image{
        display: flex;
        img{
          border-radius: 8px;
          cursor: pointer;
          height: 60px;
          position: relative;
          width: 60px;
        }
      }
      /*begin 文件的样式*/
      .file-card {
        display: flex;
        align-items: center;
        background: #f4f6f8;
        border-radius: 8px;
        padding: 8px 12px;
        width: 200px;
        position: relative;
        
        .file-card-icon {
          width: 32px;
          height: 32px;
          display: flex;
          align-items: center;
          justify-content: center;
          margin-right: 8px;
          .file-thumb {
            width: 32px;
            height: 32px;
            border-radius: 4px;
            object-fit: cover;
          }
        }
        
        .file-card-info {
          flex: 1;
          overflow: hidden;
          .file-name {
            font-size: 14px;
            color: #333;
            overflow: hidden;
            text-overflow: ellipsis;
            white-space: nowrap;
          }
          .file-size {
            font-size: 12px;
            color: #999;
          }
        }
        
        .file-card-close {
          position: absolute;
          top: -6px;
          right: -6px;
          width: 16px;
          height: 16px;
          background: #ccc;
          border-radius: 50%;
          display: flex;
          align-items: center;
          justify-content: center;
          cursor: pointer;
          color: #fff;
          font-size: 10px;
          opacity: 0;
          transition: opacity 0.2s;
          
          &:hover {
            background: #ff4d4f;
          }
        }
        
        &:hover .file-card-close {
          opacity: 1;
        }
        /*end 文件的样式*/
      }
    }
    .textarea-bottom{
      display: flex;
      flex-direction: column;
      flex: 1 1;
      min-height: 48px;
      position: relative;
      padding: 2px 4px;
      width: 100%;
      /*begin 底部样式*/
      .textarea-action-bar {
        display: flex;
        justify-content: space-between;
        align-items: center;
        width: 100%;
        margin-top: 8px;

        .left-actions {
          display: flex;
          align-items: center;
          gap: 4px;
        }
        .right-actions {
          display: flex;
          align-items: center;
          gap: 4px;
          min-width: 0;
        }
        /* 模型 + 思考强度合并芯片（点击弹出统一面板）：液态玻璃质感 */
        .model-chip {
          position: relative;
          display: inline-flex;
          align-items: center;
          justify-content: center;
          gap: 4px;
          box-sizing: border-box;
          height: 26px;
          max-width: 220px;
          min-width: 96px;
          padding: 0 16px;
          color: #8a909c;
          font-size: 12px;
          line-height: 1;
          cursor: pointer;
          flex: 0 1 auto;
          background: linear-gradient(135deg, rgba(255, 255, 255, 0.58) 0%, rgba(235, 245, 255, 0.36) 100%);
          border: 1px solid rgba(255, 255, 255, 0.68);
          border-radius: 8px;
          box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.8), 0 1px 2px rgba(16, 40, 80, 0.05);
          backdrop-filter: blur(10px) saturate(160%);
          -webkit-backdrop-filter: blur(10px) saturate(160%);
          transition: background-color 0.2s, color 0.2s, border-color 0.2s, box-shadow 0.2s;

          &:hover,
          &:focus-visible {
            color: #4b5563;
            background: linear-gradient(135deg, rgba(255, 255, 255, 0.82) 0%, rgba(235, 245, 255, 0.52) 100%);
            border-color: rgba(255, 255, 255, 0.88);
            box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.92), 0 2px 8px -2px rgba(24, 144, 255, 0.2);
          }

          &:focus-visible {
            outline: 2px solid rgba(10, 102, 255, 0.35);
            outline-offset: 1px;
          }

          .chip-model {
            min-width: 0;
            overflow: hidden;
            white-space: nowrap;
            text-overflow: ellipsis;
          }

          .chip-sep {
            flex: none;
            color: #c3c9d4;
          }

          .chip-thought {
            flex: none;
            white-space: nowrap;
            font-weight: 500;

            &.lv-high {
              color: #722ed1;
            }

            &.lv-medium {
              color: @primary-color;
            }

            &.lv-low {
              color: #4b5563;
            }

            &.lv-off {
              color: #a8adb8;
              font-weight: 400;
            }
          }

          .chip-caret {
            position: absolute;
            top: 50%;
            right: 6px;
            flex: none;
            margin: 0;
            font-size: 9px;
            color: #a8adb8;
            transform: translateY(-50%);
          }
        }
        /* Token 用量圆环：填充比例 = 会话累计 / 128k 上下文估算 */
        .usage-ring {
          display: inline-flex;
          align-items: center;
          justify-content: center;
          width: 28px;
          height: 28px;
          padding: 0;
          border: none;
          border-radius: 50%;
          background: transparent;
          cursor: pointer;
          flex: none;
          transition: background-color 0.2s;

          svg {
            display: block;
            width: 20px;
            height: 20px;
          }

          circle {
            fill: none;
            stroke-width: 2.4;

            &.ring-bg {
              stroke: #e5eaf2;
            }

            &.ring-in {
              stroke: @primary-color;
              stroke-linecap: round;
              transform: rotate(-90deg);
              transform-origin: center;
              transition: stroke-dasharray 0.4s, stroke 0.2s;
            }
          }

          &:hover {
            background: #f2f3f7;

            .ring-bg {
              stroke: #d6e0ef;
            }
          }

          &:focus-visible {
            outline: 2px solid rgba(10, 102, 255, 0.35);
            outline-offset: 1px;
          }

          &.hot .ring-in {
            stroke: #fa8c16;
          }
        }
        .sendBtn {
          display: inline-flex;
          align-items: center;
          justify-content: center;
          width: auto;
          padding: 4px 6px;
          height: 30px;
        }
      }
      /*end 底部样式*/
    }
  }
  &.toolbar-compact {
    .textarea-action-bar {
      flex-wrap: nowrap !important;
      row-gap: 0 !important;
      gap: 2px;

      .left-actions,
      .right-actions {
        gap: 2px;
        min-width: 0;
      }

      .right-actions {
        flex: 1 1 auto;
        justify-content: flex-end;
      }

      .action-label {
        display: none !important;
      }

      .webSearchBtn,
      .stopBtn,
      .sendBtn {
        width: 30px !important;
        min-width: 30px !important;
        max-width: 30px !important;
        height: 30px !important;
        padding: 0 !important;
        flex: 0 0 auto;
        justify-content: center;
        overflow: hidden;
      }

      .webSearchBtn :deep(.anticon) {
        margin-right: 0 !important;
      }

      .draw-icon {
        margin-right: 0 !important;
      }

      // 窄宽度下模型芯片保留“前 4 个字 + 思考强度”，不再缩成单独图标
      .model-chip {
        height: 26px;
        max-width: 124px;
        padding: 0 16px;
        gap: 3px;

        .chip-model {
          max-width: 50px;
        }
      }

      .usage-ring {
        width: 26px;
        height: 26px;
      }
    }
  }
  .chat-textarea:hover{
    border-color: #9dc1fb;
  }
  /* ---------- 语音输入按钮与反馈条 ---------- */
  .voice-btn-wrap {
    display: inline-flex;
    flex: none;
  }
  .voice-btn {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 30px;
    height: 30px;
    padding: 0;
    flex: none;
    border: 1px solid transparent;
    border-radius: 8px;
    background: transparent;
    color: #3d4353;
    cursor: pointer;
    transition: color 0.2s ease, background-color 0.2s ease, border-color 0.2s ease, box-shadow 0.2s ease;

    &:not(:disabled):hover {
      color: #0a66ff;
      background: #f7f9fc;
      border-color: #d2d7e5;
    }

    &:focus-visible {
      outline: 2px solid rgba(10, 102, 255, 0.35);
      outline-offset: 1px;
    }

    &:disabled {
      color: #c3c9d4;
      cursor: not-allowed;
      opacity: 0.75;
    }

    &.recording {
      color: #fff;
      background: #ff4d4f;
      border-color: #ff4d4f;
      animation: voice-pulse 1.4s ease-in-out infinite;
    }
  }
  .voice-btn-spinner {
    width: 16px;
    height: 16px;
    border: 2px solid rgba(10, 102, 255, 0.2);
    border-top-color: #0a66ff;
    border-radius: 50%;
    animation: voice-spin 0.8s linear infinite;
  }
  @keyframes voice-spin {
    to {
      transform: rotate(360deg);
    }
  }
  @keyframes voice-pulse {
    0%,
    100% {
      box-shadow: 0 0 0 0 rgba(255, 77, 79, 0.45);
    }
    50% {
      box-shadow: 0 0 0 6px rgba(255, 77, 79, 0);
    }
  }
  @keyframes voice-blink {
    0%,
    100% {
      opacity: 1;
    }
    50% {
      opacity: 0.35;
    }
  }
  .voice-bar {
    position: absolute;
    left: 10px;
    right: 10px;
    bottom: calc(100% + 8px);
    z-index: 30;
    display: flex;
    align-items: center;
    gap: 8px;
    min-height: 38px;
    padding: 6px 10px;
    box-sizing: border-box;
    background: #fff;
    border: 1px solid #d2d7e5;
    border-radius: 10px;
    box-shadow: 0 8px 22px -8px rgba(16, 40, 80, 0.26);
    color: #3d4353;
    font-size: 12px;
    line-height: 1.2;
    white-space: nowrap;
    overflow: hidden;

    .voice-rec-dot {
      width: 8px;
      height: 8px;
      border-radius: 50%;
      background: #ff4d4f;
      flex: none;
      animation: voice-blink 1s ease-in-out infinite;
    }

    .voice-wave {
      display: inline-flex;
      align-items: center;
      gap: 2px;
      height: 18px;
      flex: none;

      i {
        display: block;
        width: 2.5px;
        height: 16px;
        border-radius: 2px;
        background: #ff7875;
        transform-origin: center;
        transition: transform 0.1s linear;
      }
    }

    .voice-time {
      flex: none;
      font-weight: 600;
      font-variant-numeric: tabular-nums;
      color: #1f2430;
    }

    .voice-session-time,
    .voice-hint {
      min-width: 0;
      overflow: hidden;
      text-overflow: ellipsis;
      color: #6b7280;
    }

    .voice-status {
      min-width: 0;
      overflow: hidden;
      text-overflow: ellipsis;
      font-weight: 500;
      color: #1f2430;
    }

    .voice-spinner {
      width: 14px;
      height: 14px;
      flex: none;
      border: 2px solid rgba(10, 102, 255, 0.2);
      border-top-color: #0a66ff;
      border-radius: 50%;
      animation: voice-spin 0.8s linear infinite;
    }

    .voice-actions {
      margin-left: auto;
      display: inline-flex;
      align-items: center;
      gap: 6px;
      flex: none;
    }

    .voice-action-btn {
      height: 26px;
      padding: 0 10px;
      border: 1px solid #d2d7e5;
      border-radius: 6px;
      background: #fff;
      color: #3d4353;
      font-size: 12px;
      line-height: 24px;
      cursor: pointer;
      transition: all 0.15s ease;

      &:hover {
        color: #0a66ff;
        border-color: #9dc1fb;
        background: #f5f9ff;
      }

      &:focus-visible {
        outline: 2px solid rgba(10, 102, 255, 0.35);
        outline-offset: 1px;
      }

      &.primary {
        color: #fff;
        background: #0a66ff;
        border-color: #0a66ff;

        &:hover {
          color: #fff;
          background: #0958d9;
          border-color: #0958d9;
        }
      }
    }

    &.is-recording {
      border-color: #ffccc7;
      background: #fffafa;
    }
  }
  .chat-textarea.toolbar-compact {
    .voice-btn {
      width: 30px;
      height: 30px;
    }
    .voice-bar {
      left: 6px;
      right: 6px;
      gap: 6px;
      padding: 5px 8px;
      .voice-hint {
        display: none;
      }
    }
  }
  .sr-only {
    position: absolute;
    width: 1px;
    height: 1px;
    padding: 0;
    margin: -1px;
    overflow: hidden;
    clip: rect(0, 0, 0, 0);
    white-space: nowrap;
    border: 0;
  }
  @media (prefers-reduced-motion: reduce) {
    .voice-btn.recording,
    .voice-rec-dot,
    .voice-btn-spinner,
    .voice-spinner {
      animation: none;
    }
  }
  .textarea-active{
    border-color: #98bdfa !important;
  }
  :deep(.ant-divider-vertical){
    margin: 0 2px;
  }
  .upload-icon{
    cursor: pointer;
    position: absolute;
    background-color: #1D1C23;
    color: white;
    border-radius: 50%;
    padding: 4px;
    display: none;
    align-items: center;
    justify-content: center;
    box-shadow: 0 2px 4px #e6e6e6;
    margin-left: 44px;
    margin-top: -4px;
  }
  .top-image:hover{
    .upload-icon{
      display: flex;
    }
  }
  
  @media (max-width: 600px) {
    //手机下的样式 平板不需要调整
    .footer{
      padding: 0;
    }
    .chatWrap{
      padding: 10px 10px 10px 0;
    }
    .main .chatContentArea{
      padding: 10px 0 0 10px;
    }
  }
</style>
<style lang="less">
 .ai-chat-message{
   z-index: 9999 !important;
 }

 .chat-upload-dropdown .ant-dropdown-menu{
   border-radius: 10px;
   padding: 6px 4px;
 }
 .chat-upload-dropdown .ant-dropdown-menu-item:hover{
   background-color: #f0f6ff;
 }

 /* 液态玻璃弹层：模型面板与 Token 用量面板共用（popover 挂载在 body 下，这里用固定颜色不依赖主题变量） */
 .ai-model-panel,
 .ai-usage-popover {
   --antd-arrow-background-color: rgba(244, 249, 255, 0.82);

   .ant-popover-inner {
     position: relative;
     overflow: hidden;
     background-color: rgba(255, 255, 255, 0.42);
     background-image: linear-gradient(135deg, rgba(255, 255, 255, 0.68) 0%, rgba(235, 245, 255, 0.56) 55%, rgba(243, 247, 253, 0.42) 100%);
     border: 1px solid rgba(255, 255, 255, 0.72);
     border-radius: 14px;
     box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.9), inset 0 -1px 0 rgba(255, 255, 255, 0.35),
       0 0 0 1px rgba(23, 43, 99, 0.06), 0 2px 6px rgba(10, 30, 70, 0.08), 0 18px 42px -16px rgba(10, 30, 70, 0.34);
     backdrop-filter: blur(22px) saturate(180%);
     -webkit-backdrop-filter: blur(22px) saturate(180%);

     // 顶部高光 + 底部折射色，增强液态玻璃的通透与层次
     &::before {
       content: '';
       position: absolute;
       inset: 0;
       pointer-events: none;
       border-radius: inherit;
       background: radial-gradient(120% 80% at 12% 0%, rgba(255, 255, 255, 0.85) 0%, rgba(255, 255, 255, 0) 46%),
         radial-gradient(90% 70% at 100% 100%, rgba(24, 144, 255, 0.16) 0%, rgba(24, 144, 255, 0) 60%);
     }

     > * {
       position: relative;
       z-index: 1;
     }
   }

   .ant-popover-inner-content {
     padding: 10px 12px;
   }

   .ant-popover-arrow::before {
     background: rgba(244, 249, 255, 0.82);
   }
 }

 /* 模型 + 思考强度合并面板（popover 渲染在组件外，必须用非 scoped 全局样式） */
 .ai-model-panel {
   .model-panel {
     min-width: 216px;
     max-width: ~"min(288px, calc(100vw - 24px))";
     font-size: 13px;

     .mp-section {
       padding: 2px 0 4px;

       & + .mp-section {
         margin-top: 4px;
         padding-top: 8px;
         border-top: 1px solid #f0f2f5;
       }
     }

     .mp-title {
       padding: 2px 8px 6px;
       font-size: 12px;
       font-weight: 600;
       color: #344054;
     }

     .mp-list {
       max-height: 228px;
       overflow-y: auto;
     }

     .mp-row {
       display: flex;
       align-items: center;
       gap: 8px;
       padding: 7px 8px;
       cursor: pointer;
       border-radius: 8px;
       transition: background-color 0.15s;

       &:hover {
         background: #f5f8fc;
       }

       .mp-name {
         min-width: 0;
         overflow: hidden;
         text-overflow: ellipsis;
         white-space: nowrap;
         font-size: 13px;
         color: #344054;
       }

       .mp-provider {
         flex: 1;
         min-width: 0;
         overflow: hidden;
         text-overflow: ellipsis;
         white-space: nowrap;
         text-align: right;
         font-size: 11px;
         color: #98a2b3;
       }

       .mp-check {
         flex: none;
         margin-left: auto;
         color: #0a66ff;
         font-size: 12px;
       }

       &.active {
         background: rgba(10, 102, 255, 0.06);

         .mp-name {
           color: #0a66ff;
           font-weight: 500;
         }
       }
     }

     .mp-empty {
       padding: 8px;
       color: #98a2b3;
       font-size: 12px;
     }

     .mp-thoughts {
       display: flex;
       gap: 4px;
       padding: 2px;
       border-radius: 8px;
       background: #f2f4f7;

       .mp-thought-btn {
         flex: 1;
         height: 28px;
         padding: 0;
         border: none;
         border-radius: 6px;
         background: transparent;
         color: #667085;
         font-size: 12px;
         cursor: pointer;
         transition: background-color 0.15s, color 0.15s, box-shadow 0.15s;

         &:hover {
           color: #344054;
         }

         &.active {
           color: #0a66ff;
           font-weight: 600;
           background: #fff;
           box-shadow: 0 1px 3px rgba(16, 40, 80, 0.14);
         }
       }
     }
   }
 }

 /* Token 消耗统计弹层（popover 渲染在组件外，必须用非 scoped 全局样式） */
 .ai-usage-popover {
   .usage-panel {
     min-width: 216px;
     max-width: ~"min(272px, calc(100vw - 24px))";
     font-size: 12px;

     .usage-head {
       display: flex;
       align-items: baseline;
       justify-content: space-between;
       margin-bottom: 8px;

       .usage-title {
         font-size: 13px;
         font-weight: 600;
         color: rgba(0, 0, 0, 0.88);
       }

       .usage-sub {
         color: #98a2b3;
         font-size: 11px;
       }
     }

     .usage-total {
       display: flex;
       align-items: baseline;
       gap: 8px;

       .usage-total-num {
         font-size: 22px;
         font-weight: 600;
         color: #1890ff;
       }

       .usage-calls {
         color: #98a2b3;
       }
     }

     .usage-bar {
       display: flex;
       height: 6px;
       border-radius: 3px;
       overflow: hidden;
       background: #52c41a33;
       margin: 8px 0 4px;

       .usage-bar-in {
         background: #1890ff;
         transition: width 0.3s;
       }
     }

     .usage-breakdown {
       display: flex;
       align-items: center;
       gap: 4px;
       color: #667085;

       .dot {
         width: 6px;
         height: 6px;
         border-radius: 50%;
         display: inline-block;

         &.in {
           background: #1890ff;
           margin-left: 8px;
         }

         &.out {
           background: #52c41a;
         }
       }
     }

     .usage-ring-row {
       display: flex;
       align-items: center;
       justify-content: space-between;
       gap: 8px;
       margin-top: 8px;
       color: #98a2b3;
       font-size: 11px;

       .usage-ring-percent {
         color: #1890ff;
         font-weight: 600;
       }
     }

     .usage-empty {
       padding: 4px 0;
       color: #98a2b3;
       font-size: 12px;
     }

     .usage-est {
       margin-top: 6px;
       color: #d46b08;
       font-size: 11px;
     }
   }
 }
</style>
