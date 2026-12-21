<template>
  <div ref="chatContainerRef" class="chat-container" :style="chatContainerStyle">
    <div v-if="pageError" class="chat-error-state">
      <a-result status="warning" :title="pageError" sub-title="请联系分享者确认链接状态后重试" />
    </div>
    <template v-else-if="dataSource">
      <div v-if="isMultiSession" class="leftArea" :class="[expand ? 'expand' : 'shrink']">
        <div class="content">
          <slide
            :source="source"
            v-if="uuid"
            :dataSource="dataSource"
            @save="handleSave"
            :prologue="prologue"
            :appData="appData"
            :usingContext="usingContext"
            @toggle-using-context="toggleUsingContext"
            @click="handleChatClick"
          ></slide>
        </div>
        <div class="toggle-btn" @click="handleToggle">
          <span class="icon">
            <svg viewBox="0 0 16 16" fill="none" xmlns="http://www.w3.org/2000/svg">
              <path
                d="M5.64645 3.14645C5.45118 3.34171 5.45118 3.65829 5.64645 3.85355L9.79289 8L5.64645 12.1464C5.45118 12.3417 5.45118 12.6583 5.64645 12.8536C5.84171 13.0488 6.15829 13.0488 6.35355 12.8536L10.8536 8.35355C11.0488 8.15829 11.0488 7.84171 10.8536 7.64645L6.35355 3.14645C6.15829 2.95118 5.84171 2.95118 5.64645 3.14645Z"
                fill="currentColor"
              ></path>
            </svg>
          </span>
        </div>
      </div>
      <div class="rightArea" :class="[expand ? 'expand' : 'shrink']">
        <chat
          url="/airag/chat/send"
          v-if="uuid && chatVisible"
          :uuid="uuid"
          :historyData="chatData"
          type="view"
          @save="handleSave"
          :formState="appData"
          :prologue="prologue"
          :presetQuestion="presetQuestion"
          @reload-message-title="reloadMessageTitle"
          :chatTitle="chatTitle"
          :quickCommandData="quickCommandData"
          :showAdvertising = "showAdvertising"
          :hasExtraFlowInputs="hasExtraFlowInputs"
          :conversationSettings="getCurrentSettings"
          :usingContext="usingContext"
          :showContextButton="!isMultiSession"
          :sessionMeta="sessionMeta"
          :hide-header="hideChatHeader"
          :agentGuide="agentGuide"
          @chat-title-change="handleChatTitleChange"
          @toggle-using-context="toggleUsingContext"
          @edit-settings="handleEditSettings"
          @agent-action="emit('agent-action', $event)"
          @conversation-change="handleConversationChange"
          ref="chatRef"
        ></chat>
      </div>
      <!-- [issues/8545]新建AI应用的时候只能选择没有自定义参数的AI流程 -->
      <ConversationSettingsModal
        ref="settingsModalRef"
        :flowInputs="flowInputs"
        :conversationId="uuid"
        :existingSettings="getCurrentSettings"
        :appId="appData?.id"
        :shareToken="appData?.shareToken"
        @ok="handleSettingsOk"
      />
    </template>
    <Loading :loading="loading" tip="加载中，请稍后"></Loading>
  </div>
</template>

<script setup lang="ts">
  import slide from './slide.vue';
  import chat from './chat.vue';
  import ConversationSettingsModal from './components/ConversationSettingsModal.vue';
  import { Spin, message } from 'ant-design-vue';
  import { ref, watch, nextTick, onUnmounted, onMounted, computed } from 'vue';
  import type { PropType } from 'vue';
  import { useUserStore } from '/@/store/modules/user';
  import { JEECG_CHAT_KEY } from '/@/enums/cacheEnum';
  import { defHttp } from '/@/utils/http/axios';
  import { useRouter } from 'vue-router';
  import { useAppInject } from "@/hooks/web/useAppInject";
  import Loading from '@/components/Loading/src/Loading.vue';
  import { getChatErrorMessage } from './chatError';
  import { getGeneralAgentInfo, getGeneralAgentGuide } from './generalAgent.api';
  import type { AgentGuide } from './generalAgent.api';
  import {
    applyReportContext,
    applySessionMeta,
    focusConversationSignal,
    unifiedChatState,
  } from '/@/views/super/airag/shreport/unifiedChatBridge';

  const props = defineProps({
    /** 开启后不再从路由读取应用id和参数，固定为系统默认助手（悬浮窗挂在布局层，当前路由是任意业务页面） */
    ignoreRoute: { type: Boolean, default: false },
    /** 会话列表是否展开（v-model:expand）；不传时由组件内部维护 */
    expand: { type: Boolean as PropType<boolean | undefined>, default: undefined },
    /** 是否把容器高度锁定为挂载时的像素高度；窗口尺寸会变的场景（悬浮窗）需关闭 */
    lockHeight: { type: Boolean, default: true },
    /** 悬浮窗标题栏已展示会话标题时，隐藏聊天区自带的标题 */
    hideChatHeader: { type: Boolean, default: false },
  });
  // agent-action：聊天里的动作类工具（打开页面、生成报告）执行成功后，交给宿主处理跳转
  const emit = defineEmits(['update:expand', 'agent-action', 'chat-title-change']);

  const router = useRouter();
  const userId = useUserStore().getUserInfo?.id;
  const localKey = JEECG_CHAT_KEY + userId;
  let timer: any = null;
  let unwatch01: any = null;
  const dataSource = ref<any>({});
  const uuid = ref<string>('');
  const chatData = ref<any>([]);
  // 传了 expand 就以外部为准（如悬浮窗标题栏的历史对话按钮），否则用内部状态
  const innerExpand = ref<any>(true);
  const expand = computed({
    get: () => (props.expand === undefined ? innerExpand.value : props.expand),
    set: (value) => {
      innerExpand.value = value;
      emit('update:expand', value);
    },
  });
  const chatVisible = ref(true);
  const chatContainerRef = ref<any>(null);
  const chatContainerStyle = ref({});
  //左侧聊天信息
  const chatTitle = ref<string>('');
  // 会话标题同步给外层容器（悬浮窗标题栏）
  function handleChatTitleChange(title: string) {
    emit('chat-title-change', title);
  }
  watch(chatTitle, (value) => emit('chat-title-change', value), { immediate: true });
  //左侧聊天点击的坐标
  const chatActiveKey = ref<number>(0);
  //预置开场白
  const presetQuestion = ref<string>('');
  //加载
  const loading = ref<any>(true);
  const pageError = ref<string>('');

  const handleToggle = () => {
    expand.value = !expand.value;
  };
  //应用id
  const appId = ref<string>('');
  //应用数据
  const appData = ref<any>({});
  //开场白
  const prologue = ref<string>('');
  //快捷指令
  const quickCommandData = ref<any>([]);
  //通用智能体新建对话导航（仅通用助手路径加载，普通AI应用/分享页不加载）
  const agentGuide = ref<AgentGuide | null>(null);
  //是否显示广告位
  const showAdvertising = ref<boolean>(false);
  //对话设置弹窗ref
  const settingsModalRef = ref();
  //工作流入参列表
  const flowInputs = ref<any[]>([]);
  //当前会话的设置
  const conversationSettings = ref<Record<string, Record<string, any>>>({});
  //当前会话元数据（模型、思考模式等），作为 prop 传给 chat.vue 用于切换会话时恢复设置
  const sessionMeta = ref<any>({});
  // 发送消息是否携带历史聊天记录，历史面板与会话区共用
  const usingContext = ref(true);

  /** 切换上下文开关：按钮在历史面板里，状态和提示统一由这里处理 */
  function toggleUsingContext() {
    usingContext.value = !usingContext.value;
    if (usingContext.value) {
      message.success('当前模式下, 发送消息会携带之前的聊天记录');
    } else {
      message.warning('当前模式下, 发送消息不会携带之前的聊天记录');
    }
  }

  const priming = () => {
    dataSource.value = {
      active: '1002',
      usingContext: true,
      history: [{ id: '1002', title: '新建聊天', isEdit: false, disabled: true }],
    };
    chatTitle.value = '新建聊天';
    chatActiveKey.value = 0;
  };

  const handleSave = () => {
    // 删除标签或清空内容之后的保存
    //save(dataSource.value);
    setTimeout(() => {
      // 删除标签或清空内容也会触发watch保存，此时不需watch保存需清除
      //clearTimeout(timer);
    }, 50);
  };

  /**
   * 检查是否有额外的工作流入参
   * for [issues/8545]新建AI应用的时候只能选择没有自定义参数的AI流程
    */
  const hasExtraFlowInputs = computed(() => {
    if (!appData.value || !appData.value.metadata) {
      return false;
    }
    try {
      const metadata = typeof appData.value.metadata === 'string' 
        ? JSON.parse(appData.value.metadata) 
        : appData.value.metadata;
      const flowInputsList = metadata.flowInputs || [];
      
      // 过滤掉固定参数
      const fixedParams = ['history', 'content', 'images'];
      const extraInputs = flowInputsList.filter((input: any) => !fixedParams.includes(input.field));
      
      return extraInputs.length > 0;
    } catch (e) {
      console.error('解析metadata失败', e);
      return false;
    }
  });

  // 检查是否有必填的额外参数
  const hasRequiredFlowInputs = computed(() => {
    if (!appData.value || !appData.value.metadata) {
      return false;
    }
    try {
      const metadata = typeof appData.value.metadata === 'string' 
        ? JSON.parse(appData.value.metadata) 
        : appData.value.metadata;
      const flowInputsList = metadata.flowInputs || [];
      
      // 过滤掉固定参数，且必须是必填的
      const fixedParams = ['history', 'content', 'images'];
      const requiredInputs = flowInputsList.filter((input: any) =>
        !fixedParams.includes(input.field) && isRequired(input.required)
      );
      
      return requiredInputs.length > 0;
    } catch (e) {
      console.error('解析metadata失败', e);
      return false;
    }
  });

  /** 兼容流程元数据中 boolean、number 和 string 形式的必填标识。 */
  function isRequired(required: unknown): boolean {
    return required === true || required === 1 || required === '1' || required === 'true';
  }

  // 监听appData变化，更新flowInputs
  watch(
    () => appData.value,
    (val) => {
      if (!val || !val.metadata) {
        flowInputs.value = [];
        return;
      }
      try {
        const metadata = typeof val.metadata === 'string' 
          ? JSON.parse(val.metadata) 
          : val.metadata;
        flowInputs.value = metadata.flowInputs || [];
      } catch (e) {
        console.error('解析metadata失败', e);
        flowInputs.value = [];
      }
    },
    { immediate: true, deep: true }
  );

  // 获取当前会话的设置
  const getCurrentSettings = computed(() => {
    return conversationSettings.value[uuid.value] || {};
  });

  // 编辑对话设置
  function handleEditSettings() {
    if (settingsModalRef.value) {
      settingsModalRef.value.open();
    }
  }

  // 保存对话设置
  function handleSettingsOk(data: Record<string, any>) {
    // 保存到本地状态（会在发送消息时传给后端）
    conversationSettings.value[uuid.value] = data;
    message.success('对话设置已保存');
    
    nextTick(() => {
      chatVisible.value = true;
    });
  }

  // 监听dataSource变化执行操作
  const execute = () => {
    unwatch01 = watch(
      () => dataSource.value.active,
      (value) => {
        if (value) {
          if (value == '1002') {
            uuid.value = '1002';
            chatData.value = [];
            sessionMeta.value = {};
            chatTitle.value = "新建聊天";
            chatVisible.value = false;
            nextTick(() => {
              chatVisible.value = true;
              // 新会话且有必填参数，弹出设置弹窗
              if (hasRequiredFlowInputs.value && !conversationSettings.value['1002']) {
                if (settingsModalRef.value) {
                  settingsModalRef.value.open();
                }
              }
            });
            return;
          }
          //update-begin---author:wangshuai---date:2025-03-14---for:【QQYUN-11421】聊天，删除会话后，聊天切换到新的会话，但是聊天标题没有变---
          let values = dataSource.value.history.filter((item) => item.id === value);
          if(values && values.length>0){
            chatTitle.value = values[0]?.title
          }
          //update-end---author:wangshuai---date:2025-03-14---for:【QQYUN-11421】聊天，删除会话后，聊天切换到新的会话，但是聊天标题没有变---
          //根据选中的id查询聊天内容
          let params = { conversationId: value };
          uuid.value = value;
          defHttp.get({ url: '/airag/chat/messages', params }, { isTransformResponse: false }).then((res) => {
            if (res.success) {
              // 处理新的返回格式（包含messages和flowInputs）
              if (res.result && res.result.messages) {
                chatData.value = res.result.messages;
                sessionMeta.value = res.result;
                applySessionMeta(res.result, value);
                // 加载已保存的设置
                if (res.result.flowInputs) {
                  conversationSettings.value[value] = res.result.flowInputs;
                }
              } else if (Array.isArray(res.result)) {
                // 兼容旧格式
                chatData.value = res.result;
                sessionMeta.value = {};
              } else {
                chatData.value = [];
                sessionMeta.value = {};
              }
            } else {
              chatData.value = [];
            }
            chatVisible.value = false;
            // 新会话且有必填参数，弹出设置弹窗
            if (hasRequiredFlowInputs.value && !conversationSettings.value[value]) {
              if (settingsModalRef.value) {
                settingsModalRef.value.open();
              }
            }else{
              nextTick(() => {
                chatVisible.value = true;
              });
            }
          });
        }else{
          chatData.value = [];
          sessionMeta.value = {};
          chatTitle.value = "";
        }
      },
      { immediate: true }
    );
  };

  //是否为多会话模式
  const isMultiSession = ref<boolean>(true);
  //是否为手机
  const { getIsMobile } = useAppInject();
  //来源
  const source = ref<string>('');
  
  /**
   * 初始化聊天信息
   * @param appId
   */
  function initChartData(appId = '') {
    defHttp
      .get(
        {
          url: '/airag/chat/conversations',
          params: { appId: appId },
        },
        { isTransformResponse: false }
      )
      .then((res) => {
        if (res.success && res.result && res.result.length > 0) {
          dataSource.value.history = res.result;
          // 默认打开最近的非归档会话；已归档会话保留在“已归档”分组中可恢复
          const firstActive = res.result.find((item: any) => !item.archived);
          if (firstActive) {
            dataSource.value.active = firstActive.id;
            chatTitle.value = firstActive.title;
            chatActiveKey.value = res.result.indexOf(firstActive);
          } else {
            dataSource.value.active = '1002';
            chatTitle.value = '新建聊天';
            chatActiveKey.value = 0;
          }
        } else {
          priming();
        }
        !unwatch01 && execute();
      })
      .catch(() => {
        priming();
      }).finally(()=>{
        loading.value = false
    });
  }

  onMounted(() => {
    loading.value = true;
    // ignoreRoute 开启时不读路由
    const fromRoute = !props.ignoreRoute;
    let params: any = fromRoute ? router.currentRoute.value.params : {};
    let query: any = fromRoute ? router.currentRoute.value.query : {};
    source.value = query.source;
    if(query.source){
      showAdvertising.value = query.source === 'chatJs';
    }else{
      showAdvertising.value = false;
    }
    if (params.appId) {
      appId.value = params.appId;
      const shareToken = query.shareToken || '';
      getApplicationData(params.appId, shareToken);
      initChartData(params.appId);
    } else {
      //update-begin---author:zcode---date:20261219---for:【通用智能体】默认助手使用被标记为“通用智能体”的AI应用（提示词、模型、开场白在应用里配置）-----------
      loadGeneralAgent();
      loadGeneralAgentGuide();
      //update-end---author:zcode---date:20261219---for:【通用智能体】默认助手使用被标记为“通用智能体”的AI应用（提示词、模型、开场白在应用里配置）-----------
    }
  });

  //update-begin---author:zcode---date:20261219---for:【通用智能体】默认助手使用被标记为“通用智能体”的AI应用（提示词、模型、开场白在应用里配置）-----------
  /**
   * 系统默认助手 = 标记为“通用智能体”的 AI 应用，按应用加载（与打开一个普通应用相同）；
   * 没有配置通用智能体时，沿用内置的默认助手。
   */
  async function loadGeneralAgent() {
    const agent = await getGeneralAgentInfo().catch(() => null);
    if (agent?.id) {
      appId.value = agent.id;
      getApplicationData(agent.id);
      initChartData(agent.id);
      return;
    }
    initChartData();
    appData.value.metadata = { izDraw: '1', defaultSelect: '0' }
    quickCommandData.value = [
        { name: '山洪调查如何开展', descr: "山洪灾害风险隐患调查是如何开展的？请结合知识库说明技术路线和主要工作步骤。" },
        { name: '流域风险隐患检索', descr: "请从知识库检索黑峪河流域存在哪些山洪风险隐患，并列出隐患点明细。" },
        { name: '隐患类型有哪些', descr: "山洪灾害风险隐患调查中，隐患点分为哪些类型？请结合知识库说明各类隐患的判别依据。" },
        { name: '防范治理建议', descr: "针对山洪灾害风险隐患，在监测预警、工程治理、群测群防方面有哪些防范治理建议？请依据知识库回答。" },];
  }
  //update-end---author:zcode---date:20261219---for:【通用智能体】默认助手使用被标记为“通用智能体”的AI应用（提示词、模型、开场白在应用里配置）-----------

  /**
   * 加载通用智能体新建对话导航（配置化命令）；失败/未登录时静默降级不展示。
   */
  async function loadGeneralAgentGuide() {
    const guide = await getGeneralAgentGuide().catch(() => null);
    agentGuide.value = guide?.enabled ? guide : null;
  }

  onUnmounted(() => {
    chatData.value = [];
    chatTitle.value = "";
    prologue.value = ""
    presetQuestion.value = "";
    quickCommandData.value = [];
    agentGuide.value = null;
  })
  
  /**
   * 获取应用id
   *
   * @param appId
   * @param shareToken 分享令牌
   */
  async function getApplicationData(appId, shareToken = '') {
    pageError.value = '';
    await defHttp
      .get(
        {
          url: '/airag/chat/init',
          params: { id: appId, shareToken: shareToken || undefined },
        },
        { isTransformResponse: false }
      )
      .then((res) => {
        if (res.success) {
          appData.value = res.result;
          if (res.result && res.result.prologue) {
            prologue.value = res.result.prologue;
          }  
          if (res.result && res.result.quickCommand) {
            quickCommandData.value = JSON.parse(res.result.quickCommand);
          } 
          if (res.result && res.result.presetQuestion) {
            presetQuestion.value = res.result.presetQuestion;
          }
          if (res.result && res.result.metadata) {
            let metadata = JSON.parse(res.result.metadata);
            //判斷是否为手机模式
            if(!getIsMobile.value){
              //是否为多会话模式
              if((metadata.multiSession && metadata.multiSession === '1') || !metadata.multiSession) {
                isMultiSession.value = true;
              } else {
                isMultiSession.value = false;
                expand.value = false;
              }
            }
          }
          if(getIsMobile.value){
            isMultiSession.value = false;
            expand.value = false;
          }
        } else {
          pageError.value = getChatErrorMessage(res) || '分享链接无效或已取消发布';
          appData.value = {};
        }
      })
      .catch((error) => {
        pageError.value = error?.response?.data?.message || error?.message || '应用加载失败，请稍后重试';
        appData.value = {};
      });
  }

  /**
   * 左侧消息列表点击事件
   * @param title
   * @param index
   */
  function handleChatClick(title, index) {
    chatTitle.value = title;
    chatActiveKey.value = index;
  }

  /** 子聊天组件确认统一会话 ID（新会话/事件回传），同步全局上下文 */
  function handleConversationChange(id: string) {
    if (!id) {
      return;
    }
    unifiedChatState.conversationId = id;
    // 注意：流式期间不改 dataSource.active，避免触发会话重载打断 SSE；
    // 历史列表在下次进入/刷新时从统一会话接口获取真实 id。
  }

  /** 刷新统一会话列表并选中指定会话（工作台顶部「AI 对话」按钮 / 校验后聚焦） */
  async function focusConversationById(id: string) {
    if (!id) {
      return;
    }
    // 当前统一会话正在流式输出且就是该会话：不重载组件，避免打断 SSE
    if (unifiedChatState.generating && unifiedChatState.conversationId === id) {
      return;
    }
    const exists = (dataSource.value.history || []).some((h: any) => h.id === id);
    if (exists) {
      if (dataSource.value.active !== id) {
        dataSource.value.active = id;
      }
      return;
    }
    try {
      let filterAppId = appId.value;
      if (!filterAppId) {
        const agent = await getGeneralAgentInfo().catch(() => null);
        filterAppId = (agent as any)?.id || '';
      }
      const res = await defHttp.get(
        { url: '/airag/chat/conversations', params: { appId: filterAppId || undefined } },
        { isTransformResponse: false }
      );
      if (res?.success && Array.isArray(res.result) && res.result.length) {
        dataSource.value.history = res.result;
        const hit = res.result.find((h: any) => h.id === id);
        if (hit) {
          dataSource.value.active = id;
          chatTitle.value = hit.title;
          chatActiveKey.value = res.result.indexOf(hit);
          return;
        }
      }
    } catch (e) {
      console.warn('[AiChat]刷新会话列表失败', e);
    }
  }

  watch(
    focusConversationSignal,
    (sig) => {
      if (sig?.id) {
        focusConversationById(sig.id);
      }
    },
    { deep: true, immediate: true }
  );

  /**
   * 重新加载标题消息
   * @param text
   */
  function reloadMessageTitle(text) {
    let title = dataSource.value.history[chatActiveKey.value].title;
    if(title === '新建聊天'){
      dataSource.value.history[chatActiveKey.value].title = text;
      dataSource.value.history[chatActiveKey.value]['disabled'] = false;
    }

  }
  
  /**
   * 初始化聊天：用于icon点击
   */
  function initChat(value) {
    appId.value = value;
    getApplicationData(value);
    initChartData(value);
  }
  
  defineExpose({
    initChat
  })

  onUnmounted(() => {
    unwatch01 && unwatch01();
  });

  watch(
    () => chatContainerRef.value,
    () => {
      if (props.lockHeight && chatContainerRef.value.offsetHeight) {
        chatContainerStyle.value = { height: `${chatContainerRef.value.offsetHeight} px` };
      }
    }
  );
</script>

<style scoped lang="less">
  @width: 260px;
  .chat-container {
    height: 100%;
    width: 100%;
    position: absolute;
    background: white;
    display: flex;
    overflow: hidden;
    z-index: 800;
    border: 1px solid #eeeeee;
    :deep(.ant-spin) {
      position: absolute;
      top: 50%;
      left: 50%;
      transform: translate(-50%, -50%);
    }
  }

  .chat-error-state {
    width: 100%;
    height: 100%;
    display: flex;
    align-items: center;
    justify-content: center;
  }

  .leftArea {
    width: @width;
    transition: 0.3s left;
    position: absolute;
    left: 0;
    height: 100%;

    .content {
      width: 100%;
      height: 100%;
      overflow: hidden;
    }

    &.shrink {
      left: -@width;

      .toggle-btn {
        .icon {
          transform: rotate(0deg);
        }
      }
    }

    .toggle-btn {
      transition:
        color 0.3s cubic-bezier(0.4, 0, 0.2, 1),
        right 0.3s cubic-bezier(0.4, 0, 0.2, 1),
        left 0.3s cubic-bezier(0.4, 0, 0.2, 1),
        border-color 0.3s cubic-bezier(0.4, 0, 0.2, 1),
        background-color 0.3s cubic-bezier(0.4, 0, 0.2, 1);
      cursor: pointer;
      width: 24px;
      height: 24px;
      position: absolute;
      top: 50%;
      right: 0;
      border-radius: 50%;
      display: flex;
      align-items: center;
      justify-content: center;
      font-size: 18px;
      color: rgb(51, 54, 57);
      border: 1px solid rgb(239, 239, 245);
      background-color: #fff;
      box-shadow: 0 2px 4px 0px #e7e9ef;
      transform: translateX(50%) translateY(-50%);
      z-index: 1;
    }

    .icon {
      transition: transform 0.3s cubic-bezier(0.4, 0, 0.2, 1);
      transform: rotate(180deg);
      font-size: 18px;
      height: 18px;

      svg {
        height: 1em;
        width: 1em;
        vertical-align: top;
      }
    }
  }

  .rightArea {
    margin-left: @width;
    transition: 0.3s margin-left;

    &.shrink {
      margin-left: 0;
    }

    flex: 1;
    min-width: 0;
  }
</style>
