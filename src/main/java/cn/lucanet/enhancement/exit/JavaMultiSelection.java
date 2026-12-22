package cn.lucanet.enhancement.exit;

import java.awt.Color;
import java.awt.Graphics;
import java.awt.Point;
import java.awt.Shape;
import java.awt.event.KeyEvent;
import java.awt.geom.Rectangle2D;
import java.util.*;
import javax.swing.KeyStroke;
import javax.swing.text.*;
import javax.swing.event.*;

/** Mirrored text occurrences on the original document; delegates to any native filter. */
final class JavaMultiSelection extends DocumentFilter implements AutoCloseable {
    private static final Color CARET_COLOR=new Color(149,71,211);
    private static final Color COLUMN_COLOR=new Color(149,71,211,62);
    private static final class Site {
        final int start,end,dot;
        Site(int anchor,int dot){this.start=Math.min(anchor,dot);this.end=Math.max(anchor,dot);this.dot=dot;}
        Site(int dot){this(dot,dot);}
        int anchor(){return dot==end?start:end;}
    }
    private final JTextComponent text;private final AbstractDocument document;private final DocumentFilter previous;
    private final List<Site> carets=new ArrayList<>();
    private Color originalCaretColor;
    private boolean stylingCarets,restoreLineHighlight;
    private final List<int[]> ranges=new ArrayList<>();private final List<Object> marks=new ArrayList<>();private String needle;private int primary;private boolean applying,closed;
    private final DocumentListener changes=new DocumentListener(){public void insertUpdate(DocumentEvent e){externalEdit();}public void removeUpdate(DocumentEvent e){externalEdit();}public void changedUpdate(DocumentEvent e){}private void externalEdit(){if(!applying)close();}};
    JavaMultiSelection(JTextComponent text){this.text=text;document=text.getDocument() instanceof AbstractDocument?(AbstractDocument)text.getDocument():null;previous=document==null?null:document.getDocumentFilter();if(document!=null){document.setDocumentFilter(this);document.addDocumentListener(changes);}}
    boolean active(){return !closed;}
    boolean hasCarets(){return !closed&&!carets.isEmpty();}
    private int caretOffset(int at)throws BadLocationException{
        if(at>0&&at<document.getLength()){
            String pair=document.getText(at-1,2);
            if(pair.equals("\r\n")||Character.isSurrogatePair(pair.charAt(0),pair.charAt(1)))return at-1;
        }
        return at;
    }
    void toggleCaret(int at){
        if(closed||document==null||at<0||at>document.getLength())return;
        try{
            at=caretOffset(at);
            if(carets.isEmpty()){
                primary=caretOffset(text.getCaretPosition());
                carets.add(new Site(primary));
            }
        }catch(BadLocationException invalid){close();return;}
        int index=0;
        while(index<carets.size()&&carets.get(index).end<at)index++;
        if(index<carets.size()&&carets.get(index).start<=at){
            Site removed=carets.remove(index);
            if(removed.dot==primary&&!carets.isEmpty())primary=carets.get(0).dot;
        }else carets.add(index,new Site(at));
        showCarets();
    }
    void selectColumn(Point anchor,Point dot){
        if(closed||document==null)return;
        int from=text.viewToModel2D(anchor),to=text.viewToModel2D(dot);
        if(from<0||to<0){close();return;}
        Element lines=document.getDefaultRootElement();
        int first=lines.getElementIndex(Math.min(from,to)),last=lines.getElementIndex(Math.max(from,to));
        carets.clear();
        try{
            for(int index=first;index<=last;index++){
                Element line=lines.getElement(index);
                int start=line.getStartOffset(),end=line.getEndOffset()-1;
                Rectangle2D row=text.modelToView2D(start);
                if(row==null)continue;
                int middle=(int)row.getCenterY();
                int left=columnOffset(anchor.x,middle,start,end);
                int right=anchor.x==dot.x?left:columnOffset(dot.x,middle,start,end);
                carets.add(new Site(left,right));
            }
        }catch(BadLocationException invalid){close();return;}
        if(!carets.isEmpty())primary=carets.get(to<from?0:carets.size()-1).dot;
        showCarets();
    }
    private int columnOffset(int column,int middle,int start,int end)throws BadLocationException{
        return caretOffset(Math.max(start,Math.min(end,text.viewToModel2D(new Point(column,middle)))));
    }
    private void showCarets(){
        if(carets.isEmpty()){close();return;}
        if(carets.size()==1){
            Site only=carets.get(0);
            close();
            text.setCaretPosition(only.anchor());
            if(only.start!=only.end)text.moveCaretPosition(only.dot);
            return;
        }
        if(!stylingCarets){
            stylingCarets=true;
            originalCaretColor=text.getCaretColor();
            text.setCaretColor(CARET_COLOR);
            try{
                if(Boolean.TRUE.equals(JavaEditorContext.call(text,"getHighlightCurrentLine"))){
                    JavaEditorContext.call(text,"setHighlightCurrentLine",false);
                    restoreLineHighlight=true;
                }
            }catch(Throwable ignored){}
        }
        text.setCaretPosition(primary);
        paint();
    }
    void caretMoved(){
        if(!applying&&hasCarets()&&(text.getCaretPosition()!=primary||text.getSelectionStart()!=text.getSelectionEnd()))close();
    }
    private void paintCarets(Graphics graphics,int start,int end,Shape bounds,JTextComponent owner){
        Graphics copy=graphics.create();
        try{
            for(Site site:carets){
                Rectangle2D cursor=owner.modelToView2D(site.dot);
                if(cursor==null)continue;
                if(site.start!=site.end){
                    Rectangle2D anchor=owner.modelToView2D(site.anchor());
                    if(anchor!=null){
                        copy.setColor(COLUMN_COLOR);
                        copy.fillRect((int)Math.min(anchor.getX(),cursor.getX()),(int)cursor.getY(),
                            (int)Math.abs(cursor.getX()-anchor.getX()),(int)cursor.getHeight());
                    }
                }
                copy.setColor(CARET_COLOR);
                copy.fillRect((int)cursor.getX(),(int)cursor.getY()+1,2,Math.max(1,(int)cursor.getHeight()-2));
            }
        }catch(BadLocationException ignored){}finally{copy.dispose();}
    }
    boolean key(KeyStroke stroke){
        if(!hasCarets())return false;
        if(stroke.getKeyChar()!=KeyEvent.CHAR_UNDEFINED){
            text.replaceSelection(String.valueOf(stroke.getKeyChar()));
            return true;
        }
        int key=stroke.getKeyCode();
        if(stroke.getModifiers()!=0||key!=KeyEvent.VK_ENTER&&key!=KeyEvent.VK_TAB&&key!=KeyEvent.VK_DELETE&&key!=KeyEvent.VK_BACK_SPACE){
            close();
            return key==KeyEvent.VK_ESCAPE;
        }
        String source=text.getText();
        String code=key==KeyEvent.VK_ENTER?JavaEditing.mask(source):null;
        boolean[] codePositions=key==KeyEvent.VK_ENTER?JavaEditing.codePositions(source,true):null;
        // A column clipped at a short line can contain both ranges and empty sites.
        boolean deletingSelection=carets.stream().anyMatch(site->site.start!=site.end);
        List<JavaEditing.Change> edits=new ArrayList<>();
        for(int index=0;index<carets.size();index++){
            Site site=carets.get(index);
            int start=site.start,end=site.end;
            if(key==KeyEvent.VK_ENTER){
                JavaEditing.Change change=codePositions[start]?JavaEditing.lineBreak(source,code,start,end)
                    :new JavaEditing.Change(start,end,source.contains("\r\n")?"\r\n":"\n");
                int limit=index+1<carets.size()?carets.get(index+1).start:Integer.MAX_VALUE;
                int lower=edits.isEmpty()?0:edits.get(index-1).end;
                if(change.end>=limit||change.start<lower){
                    // Only the last caret in a shared brace gap adds the closing line.
                    String value=change.end>=limit?change.value.substring(0,change.caret):change.value;
                    change=new JavaEditing.Change(Math.max(lower,change.start),Math.min(limit,change.end),value,change.caret);
                }
                edits.add(change);
            }
            else if(key==KeyEvent.VK_TAB)edits.add(new JavaEditing.Change(start,end,"\t"));
            else{
                if(!deletingSelection&&key==KeyEvent.VK_BACK_SPACE&&start>0)start=source.startsWith("\r\n",start-2)?start-2:source.offsetByCodePoints(start,-1);
                if(!deletingSelection&&key==KeyEvent.VK_DELETE&&end<source.length())end=source.startsWith("\r\n",end)?end+2:source.offsetByCodePoints(end,1);
                edits.add(new JavaEditing.Change(start,end,""));
            }
        }
        try{applyCarets(edits,null,null,false);}catch(BadLocationException invalid){close();}
        return true;
    }
    void toggleCase() {
        String source = text.getText();
        List<String> selected = new ArrayList<>(carets.size());
        for (Site site : carets) selected.add(source.substring(site.start, site.end));
        boolean lowerCase = selected.stream().anyMatch(JavaEditing::hasUpperCase);
        List<JavaEditing.Change> edits = new ArrayList<>(carets.size());
        boolean changed = false;
        for (int index = 0; index < carets.size(); index++) {
            Site site = carets.get(index);
            String value = selected.get(index);
            String converted = JavaEditing.convertCase(value, lowerCase);
            if (!converted.equals(value)) changed = true;
            edits.add(new JavaEditing.Change(site.start, site.end, converted));
        }
        if (!changed) return;
        try { applyCarets(edits, null, null, true); }
        catch (BadLocationException invalid) { close(); }
    }
    private void applyCarets(List<JavaEditing.Change> edits,FilterBypass bypass,AttributeSet attrs,boolean keepSelection)throws BadLocationException{
        int boundary=0;
        for(JavaEditing.Change edit:edits){
            if(edit.start<boundary||edit.end>document.getLength())return;
            boundary=edit.end;
        }
        applying=true;
        try{
            JavaEditing.atomic(text,()->{
                List<Site> updated=new ArrayList<>(carets.size());
                int shift=0,index=0,nextPrimary=primary,previousEnd=-1;
                for(Site site:carets){
                    JavaEditing.Change edit=edits.get(index++);
                    int start=edit.start+shift,length=edit.end-edit.start,before=document.getLength();
                    if(index>1&&edits.get(index-2).end==edit.start)start=Math.max(start,previousEnd);
                    boolean needsEdit = length > 0 || !edit.value.isEmpty();
                    if (keepSelection) needsEdit = !edit.value.equals(document.getText(start, length));
                    if (needsEdit) {
                        if(bypass==null)document.replace(start,length,edit.value,attrs);
                        else delegate(bypass,start,length,edit.value,attrs);
                    }
                    int delta=document.getLength()-before;
                    previousEnd=start+length+delta;
                    int position=start+(edit.caret==edit.value.length()?length+delta:Math.min(edit.caret,length+delta));
                    Site next;
                    if (!keepSelection) next = new Site(position);
                    else if (site.dot == site.start) next = new Site(position, start);
                    else next = new Site(start, position);
                    if(site.dot==primary)nextPrimary=next.dot;
                    if(updated.isEmpty()||updated.get(updated.size()-1).dot!=next.dot)updated.add(next);
                    shift+=delta;
                }
                primary=nextPrimary;
                carets.clear();carets.addAll(updated);
                text.setCaretPosition(primary);
            });
        }catch(BadLocationException invalid){
            close();
            throw invalid;
        }finally{applying=false;}
        if(carets.size()<2)close();
        else paint();
    }
    void add(boolean all){if(document==null||closed)return;String source=text.getText();if(ranges.isEmpty()){
        int from=text.getSelectionStart(),to=text.getSelectionEnd();if(from==to){while(from>0&&Character.isJavaIdentifierPart(source.charAt(from-1)))from--;while(to<source.length()&&Character.isJavaIdentifierPart(source.charAt(to)))to++;}if(from==to)return;
        needle=source.substring(from,to);ranges.add(new int[]{from,to});primary=from;text.select(from,to);
    }
        int[] last=ranges.get(ranges.size()-1);
        boolean wrapped=last[0]<primary;
        int from=last[1];
        do{
            int at=source.indexOf(needle,from);
            if(at<0&&!wrapped){wrapped=true;at=source.indexOf(needle);}
            // After wrapping, a match must end before the original selection.
            if(at<0||wrapped&&at+needle.length()>primary)break;
            from=at+needle.length();
            ranges.add(new int[]{at,from});
        }while(all);
        paint();
    }
    void removeLast(){if(ranges.size()>1)ranges.remove(ranges.size()-1);else close();paint();}
    private void paint(){
        Highlighter highlighter=text.getHighlighter();
        if(highlighter==null)return;
        for(Object mark:marks)highlighter.removeHighlight(mark);
        marks.clear();
        if(closed)return;
        try{
            if(!carets.isEmpty())marks.add(highlighter.addHighlight(carets.get(0).start,carets.get(carets.size()-1).end,this::paintCarets));
            for(int[] range:ranges)marks.add(highlighter.addHighlight(range[0],range[1],new DefaultHighlighter.DefaultHighlightPainter(new Color(188,217,255))));
        }catch(BadLocationException ignored){}
        text.repaint();
    }
    @Override public void insertString(FilterBypass fb,int offset,String value,AttributeSet attrs)throws BadLocationException{replace(fb,offset,0,value,attrs);}
    @Override public void remove(FilterBypass fb,int offset,int length)throws BadLocationException{replace(fb,offset,length,"",null);}
    private void delegate(FilterBypass fb,int offset,int length,String value,AttributeSet attrs)throws BadLocationException{if(previous==null)fb.replace(offset,length,value,attrs);else previous.replace(fb,offset,length,value,attrs);}
    @Override public void replace(FilterBypass fb,int offset,int length,String value,AttributeSet attrs)throws BadLocationException{
        if(!applying&&hasCarets()){
            if(offset==primary&&length==0&&value!=null&&!value.isEmpty()&&(attrs==null||!attrs.isDefined(StyleConstants.ComposedTextAttribute))){
                List<JavaEditing.Change> edits=new ArrayList<>();
                for(Site site:carets)edits.add(new JavaEditing.Change(site.start,site.end,value));
                applyCarets(edits,fb,attrs,false);
                return;
            }
            close();
        }
        if(applying||closed||ranges.size()<2){delegate(fb,offset,length,value,attrs);return;}
        int[] active=null;for(int[] range:ranges)if(range[0]==primary){active=range;break;}
        if(active==null||offset<active[0]||offset+length>active[1]){close();delegate(fb,offset,length,value,attrs);return;}
        int relative=offset-active[0],inserted=value==null?0:value.length();List<int[]> sorted=new ArrayList<>(ranges);sorted.sort(Comparator.comparingInt(r->r[0]));
        applying=true;boolean grouped=false;try{try{JavaEditorContext.call(text,"beginAtomicEdit");grouped=true;}catch(Throwable ignored){}
            for(int i=sorted.size()-1;i>=0;i--){int[] current=sorted.get(i);int before=document.getLength();delegate(fb,current[0]+relative,length,value,attrs);int delta=document.getLength()-before;current[1]+=delta;for(int j=i+1;j<sorted.size();j++){sorted.get(j)[0]+=delta;sorted.get(j)[1]+=delta;}if(current==active)inserted=length+delta;}
            primary=active[0];
        }finally{applying=false;if(grouped)try{JavaEditorContext.call(text,"endAtomicEdit");}catch(Throwable ignored){}}
        final int caret=primary+relative+inserted;
        javax.swing.SwingUtilities.invokeLater(() -> {
            if (closed) return;
            if (text.getSelectionStart() == text.getSelectionEnd()) text.setCaretPosition(Math.min(caret, document.getLength()));
            paint();
        });
    }
    @Override public void close(){
        if(closed)return;
        closed=true;
        if(document!=null){document.removeDocumentListener(changes);if(document.getDocumentFilter()==this)document.setDocumentFilter(previous);}
        if(stylingCarets&&CARET_COLOR.equals(text.getCaretColor()))text.setCaretColor(originalCaretColor);
        if(restoreLineHighlight)try{JavaEditorContext.call(text,"setHighlightCurrentLine",true);}catch(Throwable ignored){}
        if(text.getHighlighter()!=null)for(Object mark:marks)text.getHighlighter().removeHighlight(mark);
        marks.clear();ranges.clear();carets.clear();text.repaint();
    }
}
