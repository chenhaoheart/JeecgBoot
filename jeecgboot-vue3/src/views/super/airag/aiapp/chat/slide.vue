<template>
  <div class="slide-wrap">
    <div class="header">
      <img class="header-image" :src="getImage()" />
      <div class="header-name">{{ appData.name || 'AI助手' }}</div>
      <button
        type="button"
        class="contextBtn"
        :class="{ enabled: usingContext }"
        aria-label="携带之前的聊天记录"
        :aria-pressed="!!usingContext"
        :title="usingContext ? '已开启：发送消息会携带之前的聊天记录，点击关闭' : '已关闭：发送消息不会携带之前的聊天记录，点击开启'"
        @click="emit('toggle-using-context')"
      >
        <svg
          xmlns="http://www.w3.org/2000/svg"
          xmlns:xlink="http://www.w3.org/1999/xlink"
          aria-hidden="true"
          role="img"
          class="iconify iconify--ri"
          width="18"
          height="18"
          viewBox="0 0 24 24"
        >
          <path
            fill="currentColor"
            d="M12 2c5.523 0 10 4.477 10 10s-4.477 10-10 10a9.956 9.956 0 0 1-4.708-1.175L2 22l1.176-5.29A9.956 9.956 0 0 1 2 12C2 6.477 6.477 2 12 2m0 2a8 8 0 0 0-8 8c0 1.335.326 2.618.94 3.766l.35.654l-.656 2.946l2.948-.654l.653.349A7.955 7.955 0 0 0 12 20a8 8 0 1 0 0-16m1 3v5h4v2h-6V7z"
          />
        </svg>
      </button>
    </div>
    <div class="createArea">
      <a-button type="dashed" @click="handleCreate">新建聊天</a-button>
    </div>
    <div class="session-tabs">
      <span class="session-tab" :class="{ active: view === 'active' }" @click="view = 'active'">
        会话<span v-if="activeList.length" class="tab-count">{{ activeList.length }}</span>
      </span>
      <span class="session-tab" :class="{ active: view === 'archived' }" @click="view = 'archived'">
        已归档<span v-if="archivedList.length" class="tab-count">{{ archivedList.length }}</span>
      </span>
    </div>
    <div class="historyArea">
      <ul>
        <li
          v-for="(item, index) in visibleList"
          :key="item.id"
          class="list"
          :class="[item.id == dataSource.active ? 'active' : 'normal', visibleList.length == 1 ? 'last' : '']"
          @click="handleToggleChat(item, index)"
        >
          <i class="icon message">
            <svg
              xmlns="http://www.w3.org/2000/svg"
              xmlns:xlink="http://www.w3.org/1999/xlink"
              aria-hidden="true"
              role="img"
              class="iconify iconify--ri"
              width="1em"
              height="1em"
              viewBox="0 0 24 24"
            >
              <path
                fill="currentColor"
                d="M2 8.994A5.99 5.99 0 0 1 8 3h8c3.313 0 6 2.695 6 5.994V21H8c-3.313 0-6-2.695-6-5.994zM20 19V8.994A4.004 4.004 0 0 0 16 5H8a3.99 3.99 0 0 0-4 3.994v6.012A4.004 4.004 0 0 0 8 19zm-6-8h2v2h-2zm-6 0h2v2H8z"
              ></path>
            </svg>
          </i>
          <a-input
            class="title"
            ref="inputRef"
            v-if="item.isEdit"
            :defaultValue="item.title"
            placeholder="请输入标题"
            @change="handleInputChange"
            @keyup.enter="inputBlur(item)"
            @blur="inputBlur(item)"
          />
          <span class="title" v-else>{{ item.title }}</span>
          <span class="icon edit" @click.stop="handleEdit(item)" v-if="!item.isEdit && !item.disabled">
            <svg xmlns="http://www.w3.org/2000/svg" role="img" class="iconify iconify--ri" width="1em" height="1em" viewBox="0 0 24 24">
              <path
                fill="currentColor"
                d="M6.414 15.89L16.556 5.748l-1.414-1.414L5 14.476v1.414zm.829 2H3v-4.243L14.435 2.212a1 1 0 0 1 1.414 0l2.829 2.829a1 1 0 0 1 0 1.414zM3 19.89h18v2H3z"
              ></path>
            </svg>
          </span>
          <span
            class="icon arc"
            :title="item.archived ? '取消归档' : '归档（保留数据，可在已归档中恢复）'"
            @click.stop="handleArchive(item, !item.archived)"
          >
            <svg xmlns="http://www.w3.org/2000/svg" role="img" class="iconify iconify--ri" width="1em" height="1em" viewBox="0 0 24 24">
              <path
                fill="currentColor"
                :d="item.archived
                  ? 'M12 5l-5 5h3v5h4v-5h3l-5-5zm-7-2h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zm0 2v12h14V5H5z'
                  : 'M4 3h16v4H4V3zm2 2v0h12V5H6zm-1 15V9h2v9h10V9h2v11H5zm4-7h6v2H9v-2z'"
              ></path>
            </svg>
          </span>
          <span class="icon del">
            <a-popconfirm
              :overlayStyle="{ 'z-index': 9999 }"
              title="确定删除此记录？"
              placement="bottom"
              ok-text="确定"
              cancel-text="取消"
              @confirm.stop="handleDel(item)"
            >
              <svg xmlns="http://www.w3.org/2000/svg" role="img" class="iconify iconify--ri" width="1em" height="1em" viewBox="0 0 24 24">
                <path
                  fill="currentColor"
                  d="M17 6h5v2h-2v13a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V8H2V6h5V3a1 1 0 0 1 1-1h8a1 1 0 0 1 1 1zm1 2H6v12h12zm-9 3h2v6H9zm4 0h2v6h-2zM9 4v2h6V4z"
                ></path>
              </svg>
            </a-popconfirm>
          </span>
        </li>
      </ul>
      <div v-if="!visibleList.length" class="session-empty">
        {{ view === 'archived' ? '暂无归档会话' : '暂无会话' }}
      </div>
    </div>
    <div class="left-footer" v-if="source!='chatJs'">
      AI客服由
      <a style="color: #4183c4;margin-left: 2px;margin-right: 2px" href="https://www.qiaoqiaoyun.com/aiCustomerService" target="_blank">
        JEECG AI
      </a>
      提供
    </div>
  </div>
</template>

<script setup lang="ts">
  import { computed, ref, watch } from 'vue';
  import { useRouter } from 'vue-router';
  import { defHttp } from '@/utils/http/axios';
  import { getFileAccessHttpUrl } from '@/utils/common/compUtils';
  import defaultImg from '../img/ailogo.png';
  const props = defineProps(['dataSource', 'appData','source','usingContext']);
  const emit = defineEmits(['save', 'click', 'reloadRight', 'prologue', 'toggle-using-context']);
  const inputRef = ref(null);
  const router = useRouter();
  let inputValue = '';
  const view = ref<'active' | 'archived'>('active');
  const activeList = computed(() => (props.dataSource.history || []).filter((item: any) => !item.archived));
  const archivedList = computed(() => (props.dataSource.history || []).filter((item: any) => !!item.archived));
  const visibleList = computed(() => (view.value === 'archived' ? archivedList.value : activeList.value));
  //新建聊天
  const handleCreate = () => {
    view.value = 'active';
    const uuid = getUuid();
    props.dataSource.history.unshift({ title: '新建聊天', id: uuid, isEdit: false, disabled: true });
    // 新建第一个(需要高亮选中)
    props.dataSource.active = uuid;
    emit('click', "新建聊天", 0);
  };
  // 切换聊天
  const handleToggleChat = (item, index) => {
    if (item.id != props.dataSource.active) {
      props.dataSource.active = item.id;
      emit('click', item.title, index);
    }
  };
  const handleInputChange = (e) => {
    inputValue = e.target.value.trim();
  };
  // 失去焦点
  const inputBlur = (item) => {
    if (!item.isEdit) {
      return;
    }
    item.isEdit = false;
    item.title = inputValue;
    defHttp
      .put(
        {
          url: '/airag/chat/conversation/update/title',
          params: { id: item.id, title: inputValue },
        },
        { joinParamsToUrl: true }
      )
      .then((res) => {});
  };
  // 编辑
  const handleEdit = (item) => {
    console.log(item);
    item.isEdit = true;
    inputValue = item.title;
  };
  // 保存
  const handleSave = (item) => {
    item.isEdit = false;
    item.title = inputValue;
  };

  /**
   * 删除
   * @param data
   */
  function handleDel(data) {
    const findIndex = props.dataSource.history.findIndex((item) => item.id == data.id);
    if (findIndex != -1) {
      props.dataSource.history.splice(findIndex, 1);
      // 删除的是当前active的，active往前移，前面没了往后移。
      if (props.dataSource.history.length) {
        if (props.dataSource.active == data.id) {
          if (findIndex > 0) {
            props.dataSource.active = props.dataSource.history[findIndex - 1].id;
          } else {
            props.dataSource.active = props.dataSource.history[0].id;
          }
        }
        emit('click', props.dataSource.history[0].title, findIndex);
      } else {
        //  删没了（删除了最后一个）
        handleCreate();
      }
    }
    //update-begin---author:wangshuai---date:2025-03-12---for:【QQYUN-11560】新建聊天内容为空，无法删除---
    if(data.disabled){
      return;
    }
    //update-end---author:wangshuai---date:2025-03-12---for:【QQYUN-11560】新建聊天内容为空，无法删除---
    defHttp.delete({
      url: '/airag/chat/conversation/' + data.id,
    },{ isTransformResponse: false });
  }

  /** 归档/取消归档统一会话（归档后进入“已归档”列表，数据与报告上下文完整保留） */
  function handleArchive(item: any, archived: boolean) {
    if (!item?.id) {
      return;
    }
    defHttp
      .post(
        {
          url: '/airag/chat/conversation/archive',
          params: { conversationId: item.id, archived },
        },
        { isTransformResponse: false }
      )
      .then((res: any) => {
        if (res && res.success === false) {
          return;
        }
        item.archived = archived;
        if (archived && item.id === props.dataSource.active) {
          const next = (props.dataSource.history || []).find((x: any) => !x.archived && x.id !== item.id);
          if (next) {
            props.dataSource.active = next.id;
            emit('click', next.title, 0);
          } else {
            handleCreate();
          }
        }
      });
  }

  // 当前选中的会话被切到归档态时，自动切到对应分组
  watch(
    () => props.dataSource.active,
    (id) => {
      const hit = (props.dataSource.history || []).find((item: any) => item.id === id);
      if (hit && hit.archived) {
        view.value = 'archived';
      } else if (hit && !hit.archived) {
        view.value = 'active';
      }
    }
  );

  /**
   * 获取图片
   */
  function getImage() {
    return props.appData.icon ? getFileAccessHttpUrl(props.appData.icon) : defaultImg;
  }

  watch(
    () => inputRef.value,
    (newVal: any) => {
      if (newVal?.length) {
        newVal[0].focus();
      }
    },
    { deep: true }
  );

  // 指定长度和基数
  const getUuid = (len = 10, radix = 16) => {
    var chars = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz'.split('');
    var uuid: any = [],
      i;
    radix = radix || chars.length;

    if (len) {
      for (i = 0; i < len; i++) uuid[i] = chars[0 | (Math.random() * radix)];
    } else {
      var r;
      uuid[8] = uuid[13] = uuid[18] = uuid[23] = '-';
      uuid[14] = '4';
      for (i = 0; i < 36; i++) {
        if (!uuid[i]) {
          r = 0 | (Math.random() * 16);
          uuid[i] = chars[i == 19 ? (r & 0x3) | 0x8 : r];
        }
      }
    }
    return uuid.join('');
  };
</script>

<style scoped lang="less">
  .slide-wrap {
    border-right: 1px solid #e5e7eb;
    height: 100%;
    display: flex;
    flex-direction: column;
    .historyArea {
      padding: 20px;
      padding-top: 0;
      flex: 1;
      min-height: 0;
      overflow: auto;
      margin-bottom: 20px;
      &::-webkit-scrollbar {
        width: 8px;
        height: 8px;
      }
    }
    .historyArea ul li:hover {
      .del,
      .arc {
        display: block;
      }
    }
    .session-tabs {
      display: flex;
      gap: 4px;
      padding: 0 20px 10px;
      .session-tab {
        flex: 1;
        text-align: center;
        padding: 5px 0;
        font-size: 13px;
        color: #98a2b3;
        cursor: pointer;
        border-bottom: 2px solid transparent;
        transition: color 0.2s, border-color 0.2s;
        &:hover {
          color: rgba(0, 0, 0, 0.85);
        }
        &.active {
          color: @primary-color;
          font-weight: 500;
          border-bottom-color: @primary-color;
        }
        .tab-count {
          margin-left: 4px;
          font-size: 10px;
          color: #b8c0cc;
        }
      }
    }
    .session-empty {
      padding: 24px 0;
      font-size: 12px;
      color: #b8c0cc;
      text-align: center;
    }
    .createArea {
      padding: 20px;
      padding-bottom: 0;
    }
    .ant-btn {
      width: 100%;
      margin-bottom: 10px;
    }
  }
  ul {
    margin-bottom: 0;
  }
  .list {
    width: 100%;
    padding-top: 0.75rem;
    padding-bottom: 0.75rem;
    padding-left: 0.75rem;
    padding-right: 0.75rem;
    border-radius: 0.375rem;
    border-width: 1px;
    cursor: pointer;
    margin-bottom: 10px;
    color: #333;
    display: flex;
    justify-content: flex-start;
    align-items: center;
    &:hover,
    &.active {
      border-color: @primary-color;
      color: @primary-color;
    }
    .edit,
    .save,
    .del,
    .arc {
      display: none;
    }
    &.active {
      .edit,
      .save,
      .del,
      .arc {
        display: block;
      }
      &.last {
        .del {
          display: none;
        }
      }
    }
    .message {
      margin-right: 8px;
    }
    // 归档与删除按钮之间留出间距，避免几个操作图标挤在一起；悬停时轻微放大并加一圈光晕
    .edit {
      margin-right: 8px;
    }
    .del {
      margin-left: 8px;
    }
    .edit,
    .arc,
    .del {
      border-radius: 4px;
      transition: transform 0.15s ease, box-shadow 0.15s ease, color 0.15s ease;
      &:hover {
        transform: scale(1.12);
        box-shadow: 0 0 0 4px fade(@primary-color, 12%);
      }
      &:active {
        transform: scale(0.94);
      }
    }
    .title {
      flex: 1;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
      font-size: 14px;
      position: relative;
      top: 2px;
      &.ant-input {
        margin-right: 20px;
      }
    }
    svg {
      vertical-align: middle;
    }
  }
  :deep(.ant-popover) {
    z-index: 9999 !important;
  }
  :deep(.ant-popconfirm) {
    z-index: 9999 !important;
  }
  .header {
    display: flex;
    align-items: center;
    padding: 20px 4px 0 4px;
    margin-left: 16px;
    .header-image {
      height: 35px;
      width: 35px;
      border-radius: 4px;
      margin-right: 10px;
    }
    .header-name {
      align-self: center;
      color: #1d2939;
      font-weight: 600;
      font-size: 16px;
    }
    // 携带历史聊天记录开关：放在历史面板标题栏右侧
    .contextBtn {
      display: flex;
      flex: none;
      align-items: center;
      justify-content: center;
      width: 28px;
      height: 28px;
      margin-left: auto;
      margin-right: 12px;
      padding: 0;
      color: #999;
      background: transparent;
      border: 0;
      border-radius: 8px;
      cursor: pointer;
      -webkit-tap-highlight-color: transparent;
      transition: color 0.15s ease, background-color 0.15s ease;
      &:hover {
        color: @primary-color;
        background: #f0f2f5;
      }
      &.enabled {
        color: @primary-color;
      }
      &:focus-visible {
        outline: 2px solid @primary-color;
        outline-offset: 2px;
      }
      svg {
        width: 18px;
        height: 18px;
      }
    }
  }
  .left-footer{
    display:flex;
    margin-right: 20px;
    font-size: 12px;
    position: absolute;
    bottom: 4px;
    left: 50px;
    width: 100%;
  }
</style>
