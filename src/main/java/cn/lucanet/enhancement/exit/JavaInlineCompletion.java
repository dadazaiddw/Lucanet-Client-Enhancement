package cn.lucanet.enhancement.exit;

import java.awt.*;
import java.awt.geom.Rectangle2D;
import java.util.*;
import javax.swing.text.*;

/** Local, deterministic line suggestions from the same document. No network or model dependency. */
final class JavaInlineCompletion implements AutoCloseable,Highlighter.HighlightPainter {
    private final JTextComponent text;private Object tag;private String snapshot,suffix;private int at;
    JavaInlineCompletion(JTextComponent text){this.text=text;}
    boolean available(){return suffix!=null&&!suffix.isEmpty()&&Objects.equals(snapshot,text.getText())&&text.getCaretPosition()==at;}
    boolean request(){close();String source=text.getText();at=text.getCaretPosition();int start=JavaEditing.lineStart(source,at);String prefix=source.substring(start,at).stripLeading();if(prefix.length()<2||!JavaEditing.codeAt(source,at)||!source.substring(at,JavaEditing.lineEnd(source,at)).isBlank())return false;
        String[] lines=source.substring(0,start).split("\\R");for(int i=lines.length-1;i>=0;i--){String line=lines[i].stripLeading();if(line.startsWith(prefix)&&line.length()>prefix.length()){suffix=line.substring(prefix.length());snapshot=source;show();return true;}}return false;
    }
    private void show(){if(tag!=null)text.getHighlighter().removeHighlight(tag);try{tag=text.getHighlighter().addHighlight(at,at,this);}catch(BadLocationException ignored){}text.repaint();}
    void accept(int mode){if(!available()){close();return;}String suggestion=suffix;int count=suggestion.length();if(mode==1){int i=0;while(i<count&&Character.isWhitespace(suggestion.charAt(i)))i++;if(i<count&&Character.isJavaIdentifierPart(suggestion.charAt(i))){while(i<count&&Character.isJavaIdentifierPart(suggestion.charAt(i)))i++;}else if(i<count)i++;count=i;}else if(mode==2){int nl=suggestion.indexOf('\n');if(nl>=0)count=nl+1;}
        String value=suggestion.substring(0,count),remaining=suggestion.substring(count);close();JavaEditing.atomic(text,()->text.replaceSelection(value));if(!remaining.isEmpty()){at=text.getCaretPosition();snapshot=text.getText();suffix=remaining;show();}
    }
    @Override public void paint(Graphics graphics,int first,int last,Shape bounds,JTextComponent owner){if(!available())return;try{Rectangle2D caret=text.modelToView2D(at);if(caret==null)return;Graphics2D g=(Graphics2D)graphics.create();g.setColor(new Color(135,140,148));g.setFont(text.getFont());g.clip(text.getVisibleRect());g.drawString(suffix,(float)caret.getX(),(float)caret.getY()+text.getFontMetrics(text.getFont()).getAscent());g.dispose();}catch(BadLocationException ignored){}}
    @Override public void close(){if(tag!=null)text.getHighlighter().removeHighlight(tag);tag=null;suffix=null;snapshot=null;text.repaint();}
}
