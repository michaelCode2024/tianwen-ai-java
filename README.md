# 天问体育 AI Java 后端服务（tianwen-ai-java）

> 基于 Java 17 + Spring Boot 3.5 + MyBatis 多模块架构构建的天问体育 AI 核心业务后端、6 语种 SEO 服务端直出层与线上单页管理后台宿主。

## 1. 业务定位与核心功能

- **赛事数据与量化简报引擎**：提供双模型（捷报/纳米）推荐列表、完场战绩核验、基于真实赔率的 6 语种零成本赛事拆解（`TianwenQuantAnalysisGenerator`）与免费神经语音播报（`/api/h5/ai-tts`）。
- **6 语种公开 SEO 服务端直出**：`TianwenSeoController` 输出 6 语种语义化赛事页、常青联赛专页、统计方法页、`/sitemap.xml`、`/robots.txt` 与 `/llms.txt`（严格沿用天问方案 C 红金视觉）。
- **直播中心聚合代理**：`TianwenSportsHubService` 通过 `x-app-id` / `x-app-secret` 鉴权对接极速赛云开放接口，提供 AI 陪看直播间、焦点赛事流与加密录像回放。
- **会员、观赛圈与星汇多链收银**：完整覆盖账号会话、72 小时观赛口令、会员订阅、U 钱包充提审核、多链支付回调及观赛圈发帖/投票/评论审核。
- **线上单页管理后台**：`ruoyi-admin/src/main/resources/static/tianwen-admin.html` 托管 `sports-admin.kitspry.com` 全功能运营工作台（遵循 `@kitspry/ui` Luminous 浅色紫靛丝绸体系）。

## 2. 模块结构与端口

| 模块 | 职责说明 |
| --- | --- |
| `ruoyi-admin/` | 主启动模块（默认端口 `:8080`）、对外业务控制器（`com.ruoyi.web.controller.tianwen.*`）、SEO 控制器与静态管理页 `tianwen-admin.html` |
| `ruoyi-system/` | 天问核心领域模型、Mapper、Service 实现（`com.ruoyi.tianwen.*`）与系统权限模块 |
| `ruoyi-framework/` | Spring Security 认证、拦截器、全局异常处理、数据源与 Redis 缓存配置 |
| `ruoyi-common/` | 通用工具类、统一响应体、常量枚举与异常基类 |
| `ruoyi-quartz/` | 定时任务调度模块 |
| `sql/` | 数据库初始化与增量迁移 SQL 脚本 |

## 3. 环境变量与配置文件

- 主配置位于 `ruoyi-admin/src/main/resources/application.yml` 与 `application-druid.yml`。
- 关键运行参数：MySQL 连接信息、Redis 连接信息、星汇支付商户配置、极速赛云开放平台 `x-app-id` / `x-app-secret`、管理员登录白名单与认证中心配置。

## 4. 编译与启动步骤

```bash
# 编译与打包（跳过测试）
mvn clean package -DskipTests

# 仅编译校验
mvn test-compile

# 运行服务（需先配置好 MySQL 与 Redis）
java -jar ruoyi-admin/target/ruoyi-admin.jar
```
