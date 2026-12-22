package cn.lucanet.enhancement.exit;

import java.awt.event.ActionEvent;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.Action;
import javax.swing.SwingUtilities;

/** 仅接管外部 Lucanet OID 链接，不拦截菜单/工作区内部导航。 */
final class LinkNavigation {
    @FunctionalInterface
    interface ProcessStarter {
        void start(List<String> command) throws IOException;
    }

    private static final ProcessStarter SYSTEM_PROCESS_STARTER = command -> new ProcessBuilder(command)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start();
    private static volatile ProcessStarter processStarter = SYSTEM_PROCESS_STARTER;

    static boolean isOidLink(String text) {
        if (text == null) { return false; }
        try {
            // ln:goto 是 opaque URI，不能使用 URI.getQuery()；先读取 scheme-specific part。
            URI uri = URI.create(text);
            if (!"ln".equalsIgnoreCase(uri.getScheme()) && !"lns".equalsIgnoreCase(uri.getScheme())) { return false; }
            String route, query;
            if (uri.isOpaque()) {
                String part = uri.getRawSchemeSpecificPart(); int split = part.indexOf('?');
                if (split < 0) { return false; }
                route = part.substring(0, split); query = part.substring(split + 1);
            } else {
                // Manager/首次登录可把原链接规范化为 ln[s]://host/goto/LNFC/db?oid=…。
                if (uri.getRawUserInfo() != null) { return false; }
                route = uri.getRawPath(); query = uri.getRawQuery();
                if (route == null || !route.startsWith("/")) { return false; }
                String authority = uri.getRawAuthority();
                if (authority != null && authority.equalsIgnoreCase("goto") && route.regionMatches(true, 0, "/LNFC/", 0, 6)) {
                    route = "goto" + route;
                } else {
                    route = route.substring(1);
                }
            }
            if (query == null || !route.matches("(?i)goto/LNFC/[^/?]+")) { return false; }
            int count = 0;
            for (String pair : query.split("&")) {
                String[] entry = pair.split("=", 2);
                if (URLDecoder.decode(entry[0], StandardCharsets.UTF_8).toLowerCase(Locale.ROOT).equals("oid")) {
                    if (entry.length != 2 || !URLDecoder.decode(entry[1], StandardCharsets.UTF_8).matches("[0-9]+")) { return false; }
                    count++;
                }
            }
            return count == 1;
        } catch (IllegalArgumentException failure) { return false; }
    }

    static boolean open(Class<?> source, String uri) {
        if (!isOidLink(uri) || !FeatureSettings.openLinksInNewWindow() || !SwingUtilities.isEventDispatchThread()) { return false; }
        return openOnEventThread(source, uri);
    }

    private static boolean openFromAnyThread(Class<?> source, String uri) {
        if (!isOidLink(uri) || !FeatureSettings.openLinksInNewWindow()) { return false; }
        if (SwingUtilities.isEventDispatchThread()) { return openOnEventThread(source, uri); }
        AtomicBoolean handled = new AtomicBoolean();
        try {
            SwingUtilities.invokeAndWait(() -> handled.set(openOnEventThread(source, uri)));
            return handled.get();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            EnhancementLog.error("LINK_NEW_WINDOW_FAILED: interrupted while dispatching to UI", failure);
            return false;
        } catch (InvocationTargetException | RuntimeException | LinkageError failure) {
            EnhancementLog.error("LINK_NEW_WINDOW_FAILED: falling back to original navigation", failure);
            return false;
        }
    }

    static boolean openDesktop(URI uri) {
        if (uri == null) { return false; }
        String link = uri.toString();
        if (!isOidLink(link) || !FeatureSettings.openLinksInNewWindow()) { return false; }
        try {
            processStarter.start(openCommand(System.getProperty("os.name", ""), link));
        } catch (IOException | RuntimeException | LinkageError failure) {
            EnhancementLog.error("LINK_NEW_WINDOW: system protocol handler failed; trying native navigation", failure);
            try {
                Class<?> source = clientNavigationSource();
                if (source != null && openFromAnyThread(source, link)) { return true; }
            } catch (RuntimeException | LinkageError fallbackFailure) {
                EnhancementLog.error("LINK_NEW_WINDOW_FAILED: native navigation fallback unavailable", fallbackFailure);
            }
            EnhancementLog.error("LINK_NEW_WINDOW_FAILED: suppressing Desktop.browse fallback for valid OID link", failure);
            return true;
        }
        EnhancementLog.info("LINK_NEW_WINDOW: system protocol handler started");
        return true;
    }

    static List<String> openCommand(String osName, String url) {
        String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
        if (os.contains("mac") || os.contains("darwin")) { return List.of("open", url); }
        if (os.contains("win")) { return List.of("rundll32.exe", "url.dll,FileProtocolHandler", url); }
        return List.of("xdg-open", url);
    }

    static void setProcessStarter(ProcessStarter starter) {
        processStarter = starter == null ? SYSTEM_PROCESS_STARTER : starter;
    }

    private static Class<?> clientNavigationSource() {
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        ClassLoader system = ClassLoader.getSystemClassLoader();
        ClassLoader runtime = LinkNavigation.class.getClassLoader();
        ClassLoader[] candidates = {context, system, runtime};
        for (ClassLoader candidate : candidates) {
            if (candidate == null) { continue; }
            try {
                Class<?> source = Class.forName("com.lucanet.assembly.summa.client.SummaClientStart", false, candidate);
                if (NativeBridge.isDesktopClient(source.getClassLoader())) { return source; }
            } catch (ClassNotFoundException | LinkageError absent) { }
        }
        return null;
    }

    private static boolean openOnEventThread(Class<?> source, String uri) {
        try {
            ClassLoader loader = source.getClassLoader();
            Class<?> controllerType = Class.forName("com.lucanet.lisa.ui.UIController", false, loader);
            Class<?> containerType = Class.forName("com.lucanet.lisa.applicationframe.UIContainer", false, loader);
            Class<?> contextType = Class.forName("com.lucanet.lisa.ui.UIContext", false, loader);
            Class<?> actionType = Class.forName("com.lucanet.lisa.useraction.AbstractUserAction", false, loader);
            AgentRuntime.connectNavigationApi(controllerType, containerType, contextType, actionType);
            Object controller = controllerType.getMethod("getInstance").invoke(null);
            Object container = controllerType.getMethod("getCurrentUIContainer").invoke(controller);
            if (container == null) { return false; }
            Object context = containerType.getMethod("getUIContext").invoke(container);
            // 此原生动作的 true 参数先创建并初始化新窗口，再在该窗口中加载完整 URI。
            // 原始数据库、OID、查询参数和 fragment 均原样交给 Lucanet 进行权限与有效性检查。
            Object action = controllerType.getMethod("createOpenHyperlinkUserAction", contextType, String.class, boolean.class)
                    .invoke(controller, context, uri, true);
            if (!(action instanceof Action) || !((Action) action).isEnabled()) { return false; }
            // Lucanet 的 VirtualSocket 会拒绝调用栈中存在 java.lang.reflect.Method 的服务请求。
            // 工厂/上下文反射已返回；通过标准 Swing Action 接口直接执行，和原生按钮一致。
            // 不能使用 Method.invoke(executeNow/actionPerformed)，也不修改或关闭原生检查。
            ((Action) action).actionPerformed(new ActionEvent(container, ActionEvent.ACTION_PERFORMED, "enhancement-external-link"));
            EnhancementLog.info("LINK_NEW_WINDOW: native Swing action completed");
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            EnhancementLog.error("LINK_NEW_WINDOW_FAILED: falling back to original navigation", failure);
            // 只有动作正常完成才能消费链接。不能因“开始执行过”而吞掉原来的 OID 跳转。
            return false;
        }
    }
}
