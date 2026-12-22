package cn.lucanet.enhancement.exit;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.win32.StdCallLibrary;
import java.awt.EventQueue;

final class WindowsJavaCompletionHook {
    private static final int WH_KEYBOARD_LL=13;
    private static final int HC_ACTION=0;
    private static final int WM_KEYDOWN=0x0100;
    private static final int WM_KEYUP=0x0101;
    private static final int WM_SYSKEYDOWN=0x0104;
    private static final int WM_SYSKEYUP=0x0105;
    private static final int WM_QUIT=0x0012;
    private static final int PM_NOREMOVE=0;
    private static final int VK_SPACE=0x20;
    private static final int VK_CONTROL=0x11;
    private static final int VK_LCONTROL=0xA2;
    private static final int VK_RCONTROL=0xA3;
    private static final int VK_SHIFT=0x10;
    private static final int VK_LSHIFT=0xA0;
    private static final int VK_RSHIFT=0xA1;
    private static final int VK_MENU=0x12;
    private static final int VK_LMENU=0xA4;
    private static final int VK_RMENU=0xA5;
    private static final int VK_LWIN=0x5B;
    private static final int VK_RWIN=0x5C;
    private static final int LLKHF_INJECTED=0x10;
    private static final int CONTROL=1;
    private static final int SHIFT=2;
    private static final int ALT=4;
    private static final int WINDOWS=8;
    private static final Pointer BLOCK=Pointer.createConstant(1);
    private final Runnable completion;
    private final Runnable stopped;
    private final LowLevelKeyboardProc procedure=this::dispatch;
    private volatile User32 user32;
    private volatile Kernel32 kernel32;
    private volatile Pointer handle;
    private volatile Thread hookThread;
    private volatile int hookThreadId;
    private volatile boolean active=true;
    private volatile boolean capturedSpace;
    private volatile boolean closeRequested;
    private int modifiers;

    WindowsJavaCompletionHook(Runnable completion,Runnable stopped) {
        this.completion=completion;
        this.stopped=stopped;
        startHookThread();
    }

    void setActive(boolean value) {
        active=value;
        if(value) {
            closeRequested=false;
            startHookThread();
        } else {
            closeRequested=true;
            if(!capturedSpace)stopHookThread();
        }
    }

    boolean isInstalled(){return handle!=null;}
    boolean isActive(){return active;}

    private synchronized void startHookThread() {
        if(hookThread!=null)return;
        Thread worker=new Thread(this::runHook,"client-enhancement-windows-keyboard-hook");
        worker.setDaemon(true);
        worker.setContextClassLoader(WindowsJavaCompletionHook.class.getClassLoader());
        hookThread=worker;
        worker.start();
    }

    private void runHook() {
        Thread worker=Thread.currentThread();
        try {
            User32 api=Native.load("user32",User32.class);
            Kernel32 kernel=Native.load("kernel32",Kernel32.class);
            user32=api;
            kernel32=kernel;
            Message message=new Message();
            api.PeekMessageW(message,null,0,0,PM_NOREMOVE);
            hookThreadId=kernel.GetCurrentThreadId();
            if(!active)return;
            initializeModifiers(api);
            Pointer installedHandle=api.SetWindowsHookExW(WH_KEYBOARD_LL,procedure,null,0);
            if(installedHandle==null)throw new IllegalStateException("SetWindowsHookExW failed: "+Native.getLastError());
            handle=installedHandle;
            int result;
            while((result=api.GetMessageW(message,null,0,0))>0) {
                api.TranslateMessage(message);
                api.DispatchMessageW(message);
            }
            if(result<0)throw new IllegalStateException("GetMessageW failed: "+Native.getLastError());
        } catch(Throwable failure) {
            active=false;
            EnhancementLog.error("JAVA_COMPLETION_HOOK_INSTALL_FAILED",failure);
        } finally {
            Pointer previous=handle;
            handle=null;
            User32 api=user32;
            if(previous!=null&&api!=null&&!api.UnhookWindowsHookEx(previous))
                EnhancementLog.error("JAVA_COMPLETION_HOOK_REMOVE_FAILED: "+Native.getLastError(),new IllegalStateException("UnhookWindowsHookEx failed"));
            hookThreadId=0;
            user32=null;
            kernel32=null;
            boolean restart;
            synchronized(this) {
                if(hookThread==worker)hookThread=null;
                restart=active;
                if(restart)startHookThread();
            }
            if(!restart)EventQueue.invokeLater(stopped);
        }
    }

    private void initializeModifiers(User32 api) {
        modifiers=asyncModifiers(api);
    }

    private Pointer dispatch(int code,Pointer message,Pointer data) {
        User32 api=user32;
        if(code!=HC_ACTION||message==null||data==null||api==null)return next(code,message,data);
        try{return dispatchEvent(api,code,message,data);}
        catch(Throwable failure){EnhancementLog.error("JAVA_COMPLETION_HOOK_CALLBACK_FAILED",failure);return next(code,message,data);}
    }

    private Pointer dispatchEvent(User32 api,int code,Pointer message,Pointer data) {
        if(!active&&!capturedSpace)return next(code,message,data);
        int kind=(int)Pointer.nativeValue(message);
        boolean down=kind==WM_KEYDOWN||kind==WM_SYSKEYDOWN;
        boolean up=kind==WM_KEYUP||kind==WM_SYSKEYUP;
        if(!down&&!up)return next(code,message,data);
        int key=data.getInt(0);
        if(key!=VK_SPACE&&modifierMask(key)==0)return next(code,message,data);
        if(key==VK_SPACE&&capturedSpace) {
            if(up) {
                capturedSpace=false;
                if(closeRequested)stopHookThread();
            }
            return BLOCK;
        }
        boolean injected=(data.getInt(8)&LLKHF_INJECTED)!=0;
        if(injected&&key!=VK_SPACE)return next(code,message,data);
        if(!injected)updateModifiers(key,down);
        int currentModifiers=modifiers|asyncModifiers(api);
        if(!active||!down||key!=VK_SPACE||(currentModifiers&CONTROL)==0||(currentModifiers&(SHIFT|ALT|WINDOWS))!=0)return next(code,message,data);
        capturedSpace=true;
        EventQueue.invokeLater(completion);
        return BLOCK;
    }

    private static int asyncModifiers(User32 api) {
        int current=0;
        if(isDown(api.GetAsyncKeyState(VK_LCONTROL))||isDown(api.GetAsyncKeyState(VK_RCONTROL)))current|=CONTROL;
        if(isDown(api.GetAsyncKeyState(VK_LSHIFT))||isDown(api.GetAsyncKeyState(VK_RSHIFT)))current|=SHIFT;
        if(isDown(api.GetAsyncKeyState(VK_LMENU))||isDown(api.GetAsyncKeyState(VK_RMENU)))current|=ALT;
        if(isDown(api.GetAsyncKeyState(VK_LWIN))||isDown(api.GetAsyncKeyState(VK_RWIN)))current|=WINDOWS;
        return current;
    }

    private void updateModifiers(int key,boolean down) {
        int mask=modifierMask(key);
        if(mask==0)return;
        if(down)modifiers|=mask;
        else if(!sideKeyDown(mask,key))modifiers&=~mask;
    }

    private boolean sideKeyDown(int mask,int genericKey) {
        User32 api=user32;
        if(api==null)return false;
        if(mask==WINDOWS)return isDown(api.GetAsyncKeyState(genericKey==VK_LWIN?VK_RWIN:VK_LWIN));
        int left=mask==CONTROL?VK_LCONTROL:mask==SHIFT?VK_LSHIFT:VK_LMENU;
        int right=mask==CONTROL?VK_RCONTROL:mask==SHIFT?VK_RSHIFT:VK_RMENU;
        if(genericKey==VK_LCONTROL)return isDown(api.GetAsyncKeyState(VK_RCONTROL));
        if(genericKey==VK_RCONTROL)return isDown(api.GetAsyncKeyState(VK_LCONTROL));
        if(genericKey==VK_LSHIFT)return isDown(api.GetAsyncKeyState(VK_RSHIFT));
        if(genericKey==VK_RSHIFT)return isDown(api.GetAsyncKeyState(VK_LSHIFT));
        if(genericKey==VK_LMENU)return isDown(api.GetAsyncKeyState(VK_RMENU));
        if(genericKey==VK_RMENU)return isDown(api.GetAsyncKeyState(VK_LMENU));
        return isDown(api.GetAsyncKeyState(left))||isDown(api.GetAsyncKeyState(right));
    }

    private static int modifierMask(int key) {
        switch(key) {
            case VK_CONTROL:case VK_LCONTROL:case VK_RCONTROL:return CONTROL;
            case VK_SHIFT:case VK_LSHIFT:case VK_RSHIFT:return SHIFT;
            case VK_MENU:case VK_LMENU:case VK_RMENU:return ALT;
            case VK_LWIN:case VK_RWIN:return WINDOWS;
            default:return 0;
        }
    }

    private static boolean isDown(short state){return (state&0x8000)!=0;}

    private void stopHookThread() {
        int threadId=hookThreadId;
        User32 api=user32;
        if(threadId!=0&&api!=null&&!api.PostThreadMessageW(threadId,WM_QUIT,Pointer.NULL,Pointer.NULL))
            EnhancementLog.error("JAVA_COMPLETION_HOOK_STOP_FAILED: "+Native.getLastError(),new IllegalStateException("PostThreadMessageW failed"));
    }

    private Pointer next(int code,Pointer message,Pointer data){
        User32 api=user32;
        return api==null?Pointer.NULL:api.CallNextHookEx(handle,code,message,data);
    }

    private interface User32 extends StdCallLibrary {
        Pointer SetWindowsHookExW(int id,LowLevelKeyboardProc procedure,Pointer module,int threadId);
        boolean UnhookWindowsHookEx(Pointer hook);
        Pointer CallNextHookEx(Pointer hook,int code,Pointer message,Pointer data);
        short GetAsyncKeyState(int key);
        boolean PeekMessageW(Message message,Pointer window,int minimum,int maximum,int remove);
        int GetMessageW(Message message,Pointer window,int minimum,int maximum);
        boolean TranslateMessage(Message message);
        Pointer DispatchMessageW(Message message);
        boolean PostThreadMessageW(int threadId,int message,Pointer wParam,Pointer lParam);
    }

    private interface Kernel32 extends StdCallLibrary {
        int GetCurrentThreadId();
    }

    private interface LowLevelKeyboardProc extends StdCallLibrary.StdCallCallback {
        Pointer callback(int code,Pointer message,Pointer data);
    }

    @Structure.FieldOrder({"window","message","wParam","lParam","time","point"})
    public static final class Message extends Structure {
        public Pointer window;
        public int message;
        public Pointer wParam;
        public Pointer lParam;
        public int time;
        public NativePoint point;
    }

    @Structure.FieldOrder({"x","y"})
    public static final class NativePoint extends Structure implements Structure.ByValue {
        public int x;
        public int y;
    }

}
