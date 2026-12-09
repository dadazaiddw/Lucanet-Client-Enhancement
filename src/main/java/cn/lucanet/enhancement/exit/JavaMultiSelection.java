package cn.lucanet.enhancement.exit;

import java.awt.Color;
import java.util.*;
import javax.swing.text.*;
import javax.swing.event.*;

/** Mirrored text occurrences on the original document; delegates to any native filter. */
final class JavaMultiSelection extends DocumentFilter implements AutoCloseable {
    private final JTextComponent text;private final AbstractDocument document;private final DocumentFilter previous;
    private final List<int[]> ranges=new ArrayList<>();private final List<Object> marks=new ArrayList<>();private String needle;private int primary;private boolean applying,closed;
    private final DocumentListener changes=new DocumentListener(){public void insertUpdate(DocumentEvent e){externalEdit();}public void removeUpdate(DocumentEvent e){externalEdit();}public void changedUpdate(DocumentEvent e){}private void externalEdit(){if(!applying)close();}};
    JavaMultiSelection(JTextComponent text){this.text=text;document=text.getDocument() instanceof AbstractDocument?(AbstractDocument)text.getDocument():null;previous=document==null?null:document.getDocumentFilter();if(document!=null){document.setDocumentFilter(this);document.addDocumentListener(changes);}}
    boolean active(){return !closed;}
    void add(boolean all){if(document==null||closed)return;String source=text.getText();if(ranges.isEmpty()){
        int from=text.getSelectionStart(),to=text.getSelectionEnd();if(from==to){while(from>0&&Character.isJavaIdentifierPart(source.charAt(from-1)))from--;while(to<source.length()&&Character.isJavaIdentifierPart(source.charAt(to)))to++;}if(from==to)return;
        needle=source.substring(from,to);ranges.add(new int[]{from,to});primary=from;text.select(from,to);
    }
        int from=ranges.get(ranges.size()-1)[1];for(int count=0;count<source.length();count++){
            int at=source.indexOf(needle,from);if(at<0){from=0;at=source.indexOf(needle);}
            if(at<0)break;final int candidate=at;if(ranges.stream().anyMatch(r->r[0]==candidate))break;ranges.add(new int[]{at,at+needle.length()});from=at+needle.length();if(!all)break;
        }paint();}
    void removeLast(){if(ranges.size()>1)ranges.remove(ranges.size()-1);else close();paint();}
    private void paint(){for(Object mark:marks)text.getHighlighter().removeHighlight(mark);marks.clear();if(closed)return;for(int[] range:ranges)try{marks.add(text.getHighlighter().addHighlight(range[0],range[1],new DefaultHighlighter.DefaultHighlightPainter(new Color(188,217,255))));}catch(BadLocationException ignored){}}
    @Override public void insertString(FilterBypass fb,int offset,String value,AttributeSet attrs)throws BadLocationException{replace(fb,offset,0,value,attrs);}
    @Override public void remove(FilterBypass fb,int offset,int length)throws BadLocationException{replace(fb,offset,length,"",null);}
    private void delegate(FilterBypass fb,int offset,int length,String value,AttributeSet attrs)throws BadLocationException{if(previous==null)fb.replace(offset,length,value,attrs);else previous.replace(fb,offset,length,value,attrs);}
    @Override public void replace(FilterBypass fb,int offset,int length,String value,AttributeSet attrs)throws BadLocationException{
        if(applying||closed||ranges.size()<2){delegate(fb,offset,length,value,attrs);return;}
        int[] active=null;for(int[] range:ranges)if(range[0]==primary){active=range;break;}
        if(active==null||offset<active[0]||offset+length>active[1]){close();delegate(fb,offset,length,value,attrs);return;}
        int relative=offset-active[0],inserted=value==null?0:value.length();List<int[]> sorted=new ArrayList<>(ranges);sorted.sort(Comparator.comparingInt(r->r[0]));
        applying=true;boolean grouped=false;try{try{JavaEditorContext.call(text,"beginAtomicEdit");grouped=true;}catch(Throwable ignored){}
            for(int i=sorted.size()-1;i>=0;i--){int[] current=sorted.get(i);int before=document.getLength();delegate(fb,current[0]+relative,length,value,attrs);int delta=document.getLength()-before;current[1]+=delta;for(int j=i+1;j<sorted.size();j++){sorted.get(j)[0]+=delta;sorted.get(j)[1]+=delta;}if(current==active)inserted=length+delta;}
            primary=active[0];
        }finally{applying=false;if(grouped)try{JavaEditorContext.call(text,"endAtomicEdit");}catch(Throwable ignored){}}
        final int caret=primary+relative+inserted;javax.swing.SwingUtilities.invokeLater(()->{if(!closed){text.setCaretPosition(Math.min(caret,document.getLength()));paint();}});
    }
    @Override public void close(){if(closed)return;closed=true;if(document!=null){document.removeDocumentListener(changes);if(document.getDocumentFilter()==this)document.setDocumentFilter(previous);}for(Object mark:marks)text.getHighlighter().removeHighlight(mark);marks.clear();ranges.clear();}
}
