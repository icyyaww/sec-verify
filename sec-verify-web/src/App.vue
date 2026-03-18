<script setup lang="ts">
</script>

<template>
  <div class="app-layout">
    <!-- 顶部导航栏 -->
    <header class="app-header">
      <div class="header-left">
        <el-icon :size="24" color="#409eff"><Shield /></el-icon>
        <h1 class="header-title">安全验收核验系统</h1>
      </div>
      <nav class="header-nav">
        <router-link to="/" class="nav-link">
          <el-icon><DataAnalysis /></el-icon>
          <span>工作台</span>
        </router-link>
        <router-link to="/history" class="nav-link">
          <el-icon><Clock /></el-icon>
          <span>历史记录</span>
        </router-link>
      </nav>
    </header>

    <!-- 主内容区 -->
    <main class="app-main">
      <router-view />
    </main>
  </div>
</template>

<style scoped>
.app-layout {
  display: flex;
  flex-direction: column;
  min-height: 100vh;
}

.app-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 56px;
  padding: 0 24px;
  background: #fff;
  border-bottom: 1px solid #e4e7ed;
  box-shadow: 0 1px 4px rgba(0, 0, 0, 0.05);
  position: sticky;
  top: 0;
  z-index: 100;
}

.header-left {
  display: flex;
  align-items: center;
  gap: 10px;
}

.header-title {
  font-size: 18px;
  font-weight: 600;
  color: #303133;
}

.header-nav {
  display: flex;
  gap: 8px;
}

.nav-link {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 8px 16px;
  border-radius: 6px;
  text-decoration: none;
  color: #606266;
  font-size: 14px;
  transition: all 0.2s;
}

.nav-link:hover {
  background: #ecf5ff;
  color: #409eff;
}

.nav-link.router-link-exact-active {
  background: #ecf5ff;
  color: #409eff;
  font-weight: 500;
}

.app-main {
  flex: 1;
  padding: 24px;
  max-width: 1400px;
  width: 100%;
  margin: 0 auto;
}
</style>
