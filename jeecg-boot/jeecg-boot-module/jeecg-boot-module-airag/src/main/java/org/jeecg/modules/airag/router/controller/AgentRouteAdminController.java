package org.jeecg.modules.airag.router.controller;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.jeecg.common.api.vo.Result;
import org.jeecg.modules.airag.router.entity.AgentGuideItem;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.entity.AgentRouteRule;
import org.jeecg.modules.airag.router.model.RouteContext;
import org.jeecg.modules.airag.router.model.RoutePreviewResult;
import org.jeecg.modules.airag.router.model.RouteSimulationRequest;
import org.jeecg.modules.airag.router.service.AgentRouteAdminService;
import org.jeecg.modules.airag.router.service.CapabilityInventoryService;
import org.jeecg.modules.airag.router.service.RouteHealthCheckService;
import org.jeecg.modules.airag.router.service.RouteSimulationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 智能体路由运营台管理接口（仅分配了 airag:router:* 权限的管理员可访问）。
 * 说明：提示词仍在 AI 应用管理维护、MCP 在 MCP 配置维护、流程在流程编排维护，本控制器只做路由配置与能力聚合。
 * 试路由不执行真实工具/子智能体/工作流，不写 pendingRoute 与路由日志。
 */
@Slf4j
@RestController
@RequestMapping("/airag/router/admin")
public class AgentRouteAdminController {

    @Autowired
    private AgentRouteAdminService adminService;
    @Autowired
    private CapabilityInventoryService capabilityInventoryService;
    @Autowired
    private RouteHealthCheckService healthCheckService;
    @Autowired
    private RouteSimulationService simulationService;

    // ============================================================ 只读 ============================================================

    @GetMapping("/overview")
    @RequiresPermissions("airag:router:view")
    public Result<?> overview() {
        try {
            return Result.OK(adminService.overview());
        } catch (Exception e) {
            return fail(e);
        }
    }

    @GetMapping("/capabilities")
    @RequiresPermissions("airag:router:view")
    public Result<?> capabilities(@RequestParam(required = false) String type,
                                  @RequestParam(required = false) String keyword,
                                  @RequestParam(required = false) Boolean unreferenced,
                                  @RequestParam(required = false, defaultValue = "false") boolean refresh) {
        try {
            return Result.OK(capabilityInventoryService.inventory(type, keyword, unreferenced, refresh));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @GetMapping("/health")
    @RequiresPermissions("airag:router:view")
    public Result<?> health(@RequestParam(required = false) String routeCode) {
        try {
            return Result.OK(healthCheckService.check(routeCode));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @GetMapping("/meta")
    @RequiresPermissions("airag:router:view")
    public Result<?> meta() {
        try {
            return Result.OK(adminService.meta());
        } catch (Exception e) {
            return fail(e);
        }
    }

    @GetMapping("/routes")
    @RequiresPermissions("airag:router:view")
    public Result<?> routes(@RequestParam(required = false) String keyword,
                            @RequestParam(required = false) String targetType,
                            @RequestParam(required = false) String status) {
        try {
            return Result.OK(adminService.listRoutes(keyword, targetType, status));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @GetMapping("/routes/{id}")
    @RequiresPermissions("airag:router:view")
    public Result<?> routeDetail(@PathVariable String id) {
        try {
            return Result.OK(adminService.routeDetail(id));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @GetMapping("/rules")
    @RequiresPermissions("airag:router:view")
    public Result<?> rules(@RequestParam(required = false) String routeCode,
                           @RequestParam(required = false) String matchType,
                           @RequestParam(required = false) String status,
                           @RequestParam(required = false) String keyword) {
        try {
            return Result.OK(adminService.listRules(routeCode, matchType, status, keyword));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @GetMapping("/configs")
    @RequiresPermissions("airag:router:view")
    public Result<?> configs() {
        try {
            return Result.OK(adminService.configs());
        } catch (Exception e) {
            return fail(e);
        }
    }

    @GetMapping("/guide/items")
    @RequiresPermissions("airag:router:view")
    public Result<?> guideItems() {
        try {
            return Result.OK(adminService.listGuideItems());
        } catch (Exception e) {
            return fail(e);
        }
    }

    // ============================================================ 路由维护 ============================================================

    @PostMapping("/routes/save")
    @RequiresPermissions("airag:router:route:edit")
    public Result<?> saveRoute(@RequestBody AgentRoute route) {
        try {
            return Result.OK(adminService.saveRoute(route));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/routes/status")
    @RequiresPermissions("airag:router:route:edit")
    public Result<?> routeStatus(@RequestBody Map<String, String> body) {
        try {
            adminService.updateRouteStatus(body.get("id"), body.get("status"));
            return Result.OK("状态已更新");
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/routes/delete")
    @RequiresPermissions("airag:router:route:delete")
    public Result<?> deleteRoute(@RequestBody Map<String, String> body) {
        try {
            return Result.OK(adminService.deleteRoute(body.get("id")));
        } catch (Exception e) {
            return fail(e);
        }
    }

    // ============================================================ 规则维护 ============================================================

    @PostMapping("/rules/save")
    @RequiresPermissions("airag:router:route:edit")
    public Result<?> saveRule(@RequestBody AgentRouteRule rule) {
        try {
            return Result.OK(adminService.saveRule(rule));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/rules/status")
    @RequiresPermissions("airag:router:route:edit")
    public Result<?> ruleStatus(@RequestBody Map<String, String> body) {
        try {
            adminService.updateRuleStatus(body.get("id"), body.get("status"));
            return Result.OK("状态已更新");
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/rules/delete")
    @RequiresPermissions("airag:router:route:delete")
    public Result<?> deleteRule(@RequestBody Map<String, String> body) {
        try {
            adminService.deleteRule(body.get("id"));
            return Result.OK("删除成功");
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/rules/test")
    @RequiresPermissions("airag:router:simulate")
    public Result<?> testRule(@RequestBody Map<String, Object> body) {
        try {
            RouteContext ctx = new RouteContext();
            Object message = body == null ? null : (body.get("message") != null ? body.get("message") : body.get("userMessage"));
            ctx.setUserMessage(message == null ? null : String.valueOf(message));
            if (body != null) {
                Object pagePath = body.get("pagePath");
                if (pagePath != null) {
                    ctx.setPagePath(String.valueOf(pagePath));
                }
                Object sessionType = body.get("sessionType");
                if (sessionType != null) {
                    ctx.setSessionType(String.valueOf(sessionType));
                }
                Object pageContext = body.get("pageContext");
                if (pageContext != null) {
                    JSONObject obj = JSON.parseObject(JSON.toJSONString(pageContext));
                    if (obj != null) {
                        ctx.setPageContext(new LinkedHashMap<>(obj));
                    }
                }
            }
            return Result.OK(adminService.testRule(ctx));
        } catch (Exception e) {
            return fail(e);
        }
    }

    // ============================================================ 全局配置 ============================================================

    @PostMapping("/configs/save")
    @RequiresPermissions("airag:router:config:edit")
    public Result<?> saveConfigs(@RequestBody Map<String, Object> body) {
        try {
            Map<String, String> values = new LinkedHashMap<>();
            if (body != null) {
                for (Map.Entry<String, Object> entry : body.entrySet()) {
                    if (entry.getKey() == null) {
                        continue;
                    }
                    Object value = entry.getValue();
                    values.put(entry.getKey(), value == null ? "" : String.valueOf(value));
                }
            }
            return Result.OK(adminService.saveConfigs(values));
        } catch (Exception e) {
            return fail(e);
        }
    }

    // ============================================================ 导航项维护 ============================================================

    @PostMapping("/guide/items/save")
    @RequiresPermissions("airag:router:route:edit")
    public Result<?> saveGuideItem(@RequestBody AgentGuideItem item) {
        try {
            return Result.OK(adminService.saveGuideItem(item));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/guide/items/status")
    @RequiresPermissions("airag:router:route:edit")
    public Result<?> guideItemStatus(@RequestBody Map<String, String> body) {
        try {
            adminService.updateGuideItemStatus(body.get("id"), body.get("status"));
            return Result.OK("状态已更新");
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/guide/items/delete")
    @RequiresPermissions("airag:router:route:delete")
    public Result<?> deleteGuideItem(@RequestBody Map<String, String> body) {
        try {
            adminService.deleteGuideItem(body.get("id"));
            return Result.OK("删除成功");
        } catch (Exception e) {
            return fail(e);
        }
    }

    // ============================================================ 试路由 ============================================================

    @PostMapping("/simulate")
    @RequiresPermissions("airag:router:simulate")
    public Result<?> simulate(@RequestBody RouteSimulationRequest request) {
        try {
            RoutePreviewResult result = simulationService.simulate(request);
            return Result.OK(result);
        } catch (Exception e) {
            return fail(e);
        }
    }

    private Result<?> fail(Exception e) {
        String message = StringUtils.defaultIfBlank(e.getMessage(), "操作失败");
        log.warn("[AgentRouterAdmin]请求失败: {}", message);
        return Result.error(message);
    }
}
