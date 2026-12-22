package cn.lucanet.enhancement.exit;

import java.util.*;
import javax.swing.event.*;
import javax.swing.text.*;
import javax.swing.undo.*;

import static cn.lucanet.enhancement.exit.JavaEditorContext.*;

/** One Lucanet undo entry for a document replacement and its native model changes. */
abstract class JavaNativeEdit extends CompoundEdit {
    private final JTextComponent text;
    private final AbstractDocument document;
    final JavaEditorContext context;
    private final String before,replacement;
    private String after;
    private final int dot,mark,start,end;
    private boolean replaying;

    JavaNativeEdit(JTextComponent text,JavaEditorContext context,String original,int start,int end,String replacement)throws Throwable {
        if(!context.isLocalMethod()||context.code==null||context.context==null||!Boolean.TRUE.equals(call(context.editor,"isUsable")))
            throw new IllegalStateException("当前 Lucanet 方法体不可编辑");
        if(!(text.getDocument() instanceof AbstractDocument))
            throw new IllegalStateException("当前编辑器无法记录撤销操作");
        this.text=text;
        this.context=context;
        this.start=start;
        this.end=end;
        this.replacement=replacement;
        document=(AbstractDocument)text.getDocument();
        before=original;
        after=before.substring(0,start)+replacement+before.substring(end);
        dot=text.getCaret().getDot();
        mark=text.getCaret().getMark();
    }

    abstract boolean modelMatches(boolean applied)throws Throwable;
    abstract void changeModel(boolean add)throws Throwable;
    String prologue(){return "";}
    void verify()throws Throwable {}

    final void apply()throws Throwable {
        Object manager=call(text,"getUndoManager");
        if(!(manager instanceof UndoableEditListener))throw new IllegalStateException("当前编辑器无法记录撤销操作");
        UndoableEditListener history=(UndoableEditListener)manager;
        if(!matches(false))throw new IllegalStateException("当前方法或代码区已变化，请重试");
        Object oldBody=call(context.part,"getBody");
        String prefix=prologue();
        after=prefix+after;

        // The native widget keeps both a Lucanet and an RSyntax undo listener. Capture the
        // document's original edits once so the entire refactor can be preflighted on replay.
        UndoableEditListener capture=event->addEdit(event.getEdit());
        List<UndoableEditListener> listeners=new ArrayList<>();
        for(UndoableEditListener listener:document.getUndoableEditListeners())
            if(listener==history||listener instanceof UndoManager)listeners.add(listener);
        if(!listeners.contains(history))throw new IllegalStateException("当前编辑器的撤销记录已变化");
        listeners.forEach(document::removeUndoableEditListener);
        document.addUndoableEditListener(capture);
        try {
            try{
                document.replace(start,end-start,replacement,null);
                if(!prefix.isEmpty())document.insertString(0,prefix,null);
            }
            finally{end();}
            if(!text.getText().equals(after))throw new IllegalStateException("Lucanet 未接受代码替换");
            stage(true,after);
            publish();
            verify();
            if(!matches(true))throw new IllegalStateException("当前方法或代码区已变化，请重试");
        }catch(Throwable failure){
            restoreDocument(failure);
            restoreModel(failure,false,oldBody);
            throw failure;
        }finally{
            document.removeUndoableEditListener(capture);
            Collections.reverse(listeners);
            listeners.forEach(document::addUndoableEditListener);
        }
        history.undoableEditHappened(new UndoableEditEvent(text,this));
        text.setCaretPosition(after.length()-before.length()+end);
        text.requestFocusInWindow();
    }

    private boolean available(boolean applied)throws Throwable {
        if(!text.isEditable()||!text.isEnabled()||text.getDocument()!=document)return false;
        JavaEditorContext current=new JavaEditorContext(text);
        if(current.code!=context.code||current.part!=context.part||current.context!=context.context
                ||!Boolean.TRUE.equals(call(context.editor,"isUsable")))return false;
        return modelMatches(applied);
    }

    private void stage(boolean add,Object caller)throws Throwable {
        if(add)changeModel(true);
        call(context.part,"setBody",caller,null);
        if(!add)changeModel(false);
    }

    void publish()throws Throwable {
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
            if(apply)text.setCaretPosition(after.length()-before.length()+end);
            else{text.setCaretPosition(mark);text.moveCaretPosition(dot);}
        }catch(Throwable failure){
            if(moved){
                try{if(apply)super.undo();else super.redo();}catch(Throwable rollback){failure.addSuppressed(rollback);}
                restoreModel(failure,!apply,previousBody);
            }
            EnhancementLog.error("JAVA_NATIVE_EDIT_REPLAY_FAILED",failure);
            RuntimeException unavailable=apply?new CannotRedoException():new CannotUndoException();
            unavailable.initCause(failure);
            throw unavailable;
        }finally{replaying=false;}
    }
}
