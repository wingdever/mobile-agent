# 工作区与权限

## 决策

workspace 落在 App 私有目录；用户文件经系统文档选择器导入。权限配置采用与 agent 同 schema 的模板，首次启动生成 App 私有副本供用户修改。`ask` 级别通过 `approval-request` 事件与 `control.confirm` 命令闭环。

## 背景与约束

Android scoped storage 下，App 私有目录可自由读写且无权限弹窗。agent 的权限配置在被 gitignore 的 `user/` 中，不能作为构建输入。

## 后果与边界

构建不依赖 agent 的 `user/`。目录树授权持久化与批量导出尚未实现。
