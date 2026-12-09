package cn.lucanet.enhancement.exit;

import java.util.*;
import javax.swing.event.*;
import javax.swing.text.*;
import javax.swing.undo.*;

import static cn.lucanet.enhancement.exit.JavaEditorContext.*;

/** One Lucanet undo entry for a document replacement and a method folder change. */
final class JavaNativeMethodEdit extends CompoundEdit {
    private final JTextComponent text;
    private final AbstractDocument document;
    private final JavaEditorContext context;
    private final Object method,folder;
    private final String before,after,name,body,signature;
    private final int dot,mark,callEnd;
    private boolean replaying;

    static void apply(JTextComponent text,JavaEditorContext context,String original,Map<String,String> plan)throws Throwable {
        if(!context.isLocalMethod()||context.code==null||context.context==null||!Boolean.TRUE.equals(call(context.editor,"isUsable")))
            throw new IllegalStateException("当前 Lucanet 方法体不可编辑");
        Object manager=call(text,"getUndoManager");
        if(!(text.getDocument() instanceof AbstractDocument)||!(manager instanceof UndoableEditListener))
            throw new IllegalStateException("当前编辑器无法记录方法抽取的撤销操作");
        UndoableEditListener history=(UndoableEditListener)manager;
        int start=Integer.parseInt(plan.get("start")),end=Integer.parseInt(plan.get("end"));
        if(!text.getText().equals(original)||start<text.getSelectionStart()||end>text.getSelectionEnd()||start>=end)
            throw new IllegalStateException("选区已变化，请重新提取方法");
        JavaNativeMethodEdit change=new JavaNativeMethodEdit(text,context,original,plan,start,end);
        if(!change.available(false))throw new IllegalStateException("所属类的方法已变化，请重新提取方法");
        Object oldBody=call(context.part,"getBody");

        // The native widget keeps both a Lucanet and an RSyntax undo listener. Capture the
        // document's original edits once so the entire refactor can be preflighted on replay.
        UndoableEditListener capture=event->change.addEdit(event.getEdit());
        List<UndoableEditListener> listeners=new ArrayList<>();
        for(UndoableEditListener listener:change.document.getUndoableEditListeners())
            if(listener==history||listener instanceof UndoManager)listeners.add(listener);
        if(!listeners.contains(history))throw new IllegalStateException("当前编辑器的撤销记录已变化");
        listeners.forEach(change.document::removeUndoableEditListener);
        change.document.addUndoableEditListener(capture);
        try {
            try{change.document.replace(start,end-start,plan.get("insert"),null);}
            finally{change.end();}
            if(!text.getText().equals(change.after))throw new IllegalStateException("Lucanet 未接受调用点替换");
            change.stage(true,change.after);
            change.publish();
            if(!change.matches(true))throw new IllegalStateException("当前方法或代码区已变化，请重新提取方法");
        }catch(Throwable failure){
            change.restoreDocument(failure);
            change.restoreModel(failure,false,oldBody);
            throw failure;
        }finally{
            change.document.removeUndoableEditListener(capture);
            Collections.reverse(listeners);
            listeners.forEach(change.document::addUndoableEditListener);
        }
        history.undoableEditHappened(new UndoableEditEvent(text,change));
        text.setCaretPosition(change.callEnd);
        text.requestFocusInWindow();
    }

    private JavaNativeMethodEdit(JTextComponent text,JavaEditorContext context,String original,Map<String,String> plan,
            int start,int end)throws Throwable {
        this.text=text;
        this.context=context;
        document=(AbstractDocument)text.getDocument();
        before=original;
        String replacement=plan.get("insert");
        after=before.substring(0,start)+replacement+before.substring(end);
        dot=text.getCaret().getDot();
        mark=text.getCaret().getMark();
        callEnd=start+replacement.length();
        folder=call(context.code,"getMethodPartFolder");
        name=plan.get("nativeMethod");
        ClassLoader loader=context.code.getClass().getClassLoader();
        Object editable=CustomJavaParts.constant(loader,"Part$Editability","EDITABLE");
        method=CustomJavaParts.method(loader,editable,plan.get("visibility"),plan.get("type"),name,
                optional(plan.get("parameters")),optional(plan.get("exceptions")),plan.get("body"));
        body=Objects.toString(call(method,"getBody"),"");
        signature=methodSignature(method);
    }

    private static String optional(String value){return value.isEmpty()?null:value;}

    private boolean available(boolean applied)throws Throwable {
        if(!text.isEditable()||!text.isEnabled()||text.getDocument()!=document)return false;
        JavaEditorContext current=new JavaEditorContext(text);
        if(current.code!=context.code||current.part!=context.part||current.context!=context.context
                ||!Boolean.TRUE.equals(call(context.editor,"isUsable")))return false;
        Object found=call(context.code,"getMethodPart",name);
        if(!applied)return found==null;
        return found==method&&containsMethod()&&signature.equals(methodSignature(method))
                &&body.equals(Objects.toString(call(method,"getBody"),""));
    }

    private boolean containsMethod()throws Throwable {
        return children(folder).stream().anyMatch(part->part==method);
    }

    private void stage(boolean add,Object caller)throws Throwable {
        if(add&&!containsMethod()){
            call(context.code,"addMethodPart",method,null);
            if(!containsMethod())throw new IllegalStateException("Lucanet 未接受新方法 "+name);
        }
        call(context.part,"setBody",caller,null);
        if(!add&&containsMethod()){
            try{call(folder,"removeChild",null,method);}catch(NoSuchMethodException legacy){declared(folder,"a",null,method);}
            if(containsMethod())throw new IllegalStateException("Lucanet 未移除方法 "+name);
        }
    }

    private void publish()throws Throwable {
        // Publish the dirty state after the native setters have updated both parts.
        call(context.code,"contentChanged",context.context);
    }

    private void restoreDocument(Throwable failure){
        replaying=true;
        try{
            if(super.canUndo())super.undo();
            text.setCaretPosition(mark);
            text.moveCaretPosition(dot);
        }
        catch(Throwable rollback){failure.addSuppressed(rollback);}
        finally{replaying=false;}
    }

    private void restoreModel(Throwable failure,boolean applied,Object caller){
        try{
            if(containsMethod()==applied&&Objects.equals(caller,call(context.part,"getBody")))return;
            stage(applied,caller);
            publish();
        }catch(Throwable rollback){failure.addSuppressed(rollback);}
    }

    @Override public boolean canUndo(){return super.canUndo()&&(replaying||matches(true));}
    @Override public boolean canRedo(){return super.canRedo()&&(replaying||matches(false));}
    private boolean matches(boolean applied){
        try{return (applied?after:before).equals(text.getText())&&available(applied);}
        catch(Throwable unavailable){return false;}
    }

    @Override public void undo(){if(!canUndo())throw new CannotUndoException();replay(false);}
    @Override public void redo(){if(!canRedo())throw new CannotRedoException();replay(true);}

    private void replay(boolean apply){
        replaying=true;
        boolean moved=false;
        Object previousBody=null;
        try{
            previousBody=call(context.part,"getBody");
            if(apply)super.redo();else super.undo();
            moved=true;
            stage(apply,apply?after:before);
            publish();
            if(apply)text.setCaretPosition(callEnd);
            else{text.setCaretPosition(mark);text.moveCaretPosition(dot);}
        }catch(Throwable failure){
            if(moved){
                try{if(apply)super.undo();else super.redo();}catch(Throwable rollback){failure.addSuppressed(rollback);}
                restoreModel(failure,!apply,previousBody);
            }
            EnhancementLog.error("JAVA_EXTRACT_METHOD_REPLAY_FAILED",failure);
            RuntimeException unavailable=apply?new CannotRedoException():new CannotUndoException();
            unavailable.initCause(failure);
            throw unavailable;
        }finally{replaying=false;}
    }
}
