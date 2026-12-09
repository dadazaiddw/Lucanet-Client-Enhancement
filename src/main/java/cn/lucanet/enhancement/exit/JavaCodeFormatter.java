package cn.lucanet.enhancement.exit;

import java.util.*;
import javax.swing.text.JTextComponent;

/** Local, linear whitespace formatter for both complete Java and Lucanet method bodies.
 * Tokens (including comments and literal contents) are never rewritten. No compiler/SDK is needed.
 */
final class JavaCodeFormatter {
    private JavaCodeFormatter(){}
    private static final String[] OPERATORS={">>>=",">>>",">>=","<<=","...","::","->","++","--","&&","||","==","!=","<=",">=","+=","-=","*=","/=","%=","&=","|=","^=","<<",">>"};
    private static final Set<String> CONTROL=Set.of("if","for","while","switch","catch","synchronized","try");
    private static final Set<String> PREFIX=Set.of("return","throw","yield","case","assert");
    private static final Set<String> AFTER_BLOCK=Set.of(";",",",")","]",".","::","(","}","else","catch","finally");
    private static final Set<String> TIGHT_BEFORE=Set.of(";",",",")","]",".","::");
    private static final Set<String> TIGHT_AFTER=Set.of("(","[",".","::","@");
    private static final Set<String> EXPRESSION_START=Set.of("(","[","{",",",";",":","?","=","->");
    private static final Set<String> TYPE_PUNCTUATION=Set.of(".",",","?","[","]","@","&");
    private static final Set<String> TYPE_DECLARATIONS=Set.of("class","interface","enum","record");
    private static final Set<String> PRIMITIVES=Set.of("int","byte","short","long","float","double","char","boolean");
    private static final Set<String> BINARY=Set.of("=","+","-","*","/","%","&","|","^","&&","||","==","!=","<",">","<=",">=","<<",">>",">>>","+=","-=","*=","/=","%=","&=","|=","^=","<<=",">>=",">>>=","?",":","->");
    private static final class Token {
        final int start,end;final String value;final boolean comment,lineComment,literal;
        boolean generic,unary,postfix,caseColon,doClose,arrayBrace,forSemicolon,castEnd,parameterList;
        int minBreaks,match=-1,firstParameterColumn;
        Token(String source,int start,int end,boolean comment,boolean lineComment,boolean literal){this.start=start;this.end=end;value=source.substring(start,end);this.comment=comment;this.lineComment=lineComment;this.literal=literal;}
        boolean is(String value){return this.value.equals(value);}
    }
    private static final class Block {
        final int indent,parens,brackets;final boolean doBlock;
        boolean casePending,caseBody;int ternaries;
        Block(int indent,int parens,int brackets,boolean doBlock){this.indent=indent;this.parens=parens;this.brackets=brackets;this.doBlock=doBlock;}
    }
    private static final class Change {
        final int start,end;final String value;
        Change(int start,int end,String value){this.start=start;this.end=end;this.value=value;}
    }
    static void format(JTextComponent editor){
        String source=editor.getText();List<Token> tokens=lex(source);if(tokens==null||tokens.isEmpty())return;
        classify(tokens);
        classifyLayout(tokens);
        int dot=editor.getCaret().getDot(),mark=editor.getCaret().getMark();
        int[] range=dot==mark?new int[]{0,source.length()}:JavaEditing.lines(editor);
        int firstNewline=source.indexOf('\n');String nl=firstNewline>0&&source.charAt(firstNewline-1)=='\r'?"\r\n":"\n";
        List<Change> changes=new ArrayList<>();Deque<Block> blocks=new ArrayDeque<>();blocks.push(new Block(0,0,0,false));
        Deque<Token> openParens=new ArrayDeque<>();int parens=0,brackets=0,column=0;Token previous=null;
        for(Token token:tokens){
            Block block=blocks.peek();
            if(!token.comment&&!token.literal&&(token.is("case")||token.is("default")))block.caseBody=false;
            token.caseColon=token.is(":")&&block.casePending&&block.ternaries==0;
            int indent=block.indent+(block.caseBody?1:0);
            if(token.is("}"))indent=Math.max(0,block.indent-1);
            else if(parens>block.parens||brackets>block.brackets)indent+=2;
            int start=previous==null?0:previous.end;String gap=source.substring(start,token.start);
            int margin=4*indent;
            if(previous!=null&&gap.indexOf('\n')>=0){
                if(!openParens.isEmpty()&&parens>block.parens&&openParens.peek().parameterList&&!previous.is("(")&&!token.is(")"))margin=openParens.peek().firstParameterColumn;
                else if(parens==block.parens&&brackets==block.brackets){
                    if(token.is(".")||BINARY.contains(previous.value)&&!previous.unary&&!previous.generic&&!previous.caseColon)margin+=8;
                    else if(!token.is("{")&&previous.is(")")&&previous.match>0&&CONTROL.contains(tokens.get(previous.match-1).value))margin+=4;
                }
            }
            String replacement;
            if(previous==null)replacement=breaks(gap,nl,margin,0);
            else {
                boolean sameLineComment=token.comment&&gap.indexOf('\n')<0;
                boolean split=previous.lineComment
                    ||token.is("}")&&!token.arrayBrace
                    ||previous.is("{")&&!previous.arrayBrace
                    ||previous.is(";")&&parens==block.parens&&brackets==block.brackets
                    ||previous.caseColon
                    ||previous.is("}")&&!previous.arrayBrace&&!AFTER_BLOCK.contains(token.value)&&!(token.is("while")&&previous.doClose);
                if(sameLineComment&&!previous.lineComment)split=false;
                boolean attach=!split&&!previous.comment&&(token.is("{")&&!token.arrayBrace||previous.is("}")&&(token.is("else")||token.is("catch")||token.is("finally")));
                if(!attach&&(split||token.minBreaks>0||gap.indexOf('\n')>=0))replacement=breaks(gap,nl,margin,Math.max(split?1:0,token.minBreaks));
                else replacement=space(previous,token,gap);
            }
            column=endColumn(replacement,column);
            if(previous!=null&&previous.parameterList)previous.firstParameterColumn=column;
            column=endColumn(token.value,column);
            // The first selected line's indentation shares a gap with the unselected newline.
            if(start<range[0]&&token.start>=range[0]&&token.start<=range[1]){
                start=range[0];gap=source.substring(start,token.start);replacement=" ".repeat(margin);
            }
            if(start>=range[0]&&token.start<=range[1]&&!gap.equals(replacement))changes.add(new Change(start,token.start,replacement));
            if(!token.comment&&!token.literal){
                if(token.is("(")){parens++;openParens.push(token);}
                else if(token.is(")")&&!openParens.isEmpty()){parens--;openParens.pop();}
                else if(token.is("["))brackets++;
                else if(token.is("]"))brackets=Math.max(0,brackets-1);
                else if(token.is("{"))blocks.push(new Block(block.indent+(block.caseBody?1:0)+1,parens,brackets,previous!=null&&previous.is("do")));
                else if(token.is("}")){if(blocks.size()>1){token.doClose=blocks.pop().doBlock;}}
                else if(token.is("case")||token.is("default")){block.casePending=true;block.ternaries=0;}
                else if(token.is("?")&&block.casePending)block.ternaries++;
                else if(token.is(":")&&block.casePending){if(block.ternaries>0)block.ternaries--;else{token.caseColon=true;block.casePending=false;block.caseBody=true;}}
                else if(token.is("->")&&block.casePending)block.casePending=false;
            }
            previous=token;
        }
        // Preserve final line separators; remove trailing horizontal whitespace only.
        if(previous.end>=range[0]&&source.length()<=range[1]){
            String tail=source.substring(previous.end),replacement=tail.replaceAll("[^\\S\\r\\n]+", "");
            if(!tail.equals(replacement))changes.add(new Change(previous.end,source.length(),replacement));
        }
        if(changes.isEmpty())return;
        StringBuilder result=new StringBuilder(range[1]-range[0]);int from=range[0];
        for(Change change:changes){result.append(source,from,change.start).append(change.value);from=change.end;}
        result.append(source,from,range[1]);
        JavaEditing.replace(editor,range[0],range[1],result.toString());
        editor.setCaretPosition(mapped(mark,changes));editor.moveCaretPosition(mapped(dot,changes));
    }
    private static int mapped(int offset,List<Change> changes){
        int delta=0;for(Change change:changes){if(offset<change.start)break;if(offset<=change.end)return change.start+delta+change.value.length();delta+=change.value.length()-(change.end-change.start);}return offset+delta;
    }
    private static int endColumn(String value,int start){
        int newline=value.lastIndexOf('\n');return newline<0?start+value.length():value.length()-newline-1;
    }
    private static String breaks(String gap,String nl,int margin,int minimum){
        int count=0;for(int i=0;i<gap.length();i++)if(gap.charAt(i)=='\n')count++;
        return nl.repeat(Math.max(minimum,Math.min(count,3)))+" ".repeat(margin);
    }
    private static String space(Token left,Token right,String original){
        String a=left.value,b=right.value;String result;
        if(left.comment||right.comment)result=" ";
        else if(left.forSemicolon)result=" ";
        else if(right.caseColon||right.arrayBrace&&(right.is("}")||left.is("]"))||left.arrayBrace&&left.is("{"))result="";
        else if(TIGHT_BEFORE.contains(b)||TIGHT_AFTER.contains(a))result="";
        else if(left.generic&&a.startsWith(">")&&right.is("("))result="";
        else if(right.generic&&(b.equals("<")||b.startsWith(">"))||left.generic&&a.equals("<"))result="";
        else if(b.equals("(")&&!CONTROL.contains(a)&&!PREFIX.contains(a))result=BINARY.contains(a)||a.equals(")")?" ":"";
        else if(b.equals("["))result="";
        else if(a.equals("{")&&b.equals("}"))result="";
        else if(left.unary&&!left.postfix)result="";
        else if(right.postfix)result="";
        else if(right.unary)result=BINARY.contains(a)||PREFIX.contains(a)||left.castEnd?" ":"";
        else result=" ";
        // Never join two previously separated tokens into ++, --, >>, /*, // or a number.
        if(result.isEmpty()&&!original.isEmpty()&&merges(a,b))return " ";
        return result;
    }
    private static boolean merges(String a,String b){
        char last=a.charAt(a.length()-1),first=b.charAt(0);
        if(Character.isJavaIdentifierPart(a.codePointBefore(a.length()))&&Character.isJavaIdentifierPart(b.codePointAt(0)))return true;
        if((Character.isDigit(last)&&first=='.')||(last=='.'&&Character.isDigit(first)))return true;
        if(last=='.'&&first=='.')return true;
        String combined=a+b;
        if(combined.startsWith("//")||combined.startsWith("/*"))return true;
        for(String operator:OPERATORS)if(operator.length()>a.length()&&combined.startsWith(operator))return true;
        return false;
    }
    private static void classify(List<Token> tokens){
        Deque<Token> generics=new ArrayDeque<>();Token prev=null;
        for(Token token:tokens){
            if(token.comment)continue;String value=token.value;
            token.unary=value.equals("!")||value.equals("~")||value.equals("++")||value.equals("--")
                ||(value.equals("+")||value.equals("-"))&&(prev==null||EXPRESSION_START.contains(prev.value)||BINARY.contains(prev.value)||PREFIX.contains(prev.value));
            token.postfix=(value.equals("++")||value.equals("--"))&&prev!=null&&(prev.is(")")||prev.is("]")||Character.isJavaIdentifierPart(prev.value.charAt(prev.value.length()-1))&&!PREFIX.contains(prev.value));
            if(token.is("<"))generics.push(token);
            else if((token.is(">")||token.is(">>")||token.is(">>>"))&&generics.size()>=value.length()){
                for(int j=0;j<value.length();j++)generics.pop().generic=true;token.generic=true;
            }else if(token.literal||!(Character.isJavaIdentifierStart(value.charAt(0))||TYPE_PUNCTUATION.contains(value)))generics.clear();
            prev=token;
        }
    }
    private static void classifyLayout(List<Token> tokens){
        Deque<Integer> delimiters=new ArrayDeque<>();
        for(int index=0;index<tokens.size();index++){
            Token token=tokens.get(index);
            if(token.is("{")||token.is("(")||token.is("["))delimiters.push(index);
            else if(!delimiters.isEmpty()&&(token.is("}")||token.is(")")||token.is("]"))){
                int open=delimiters.pop();Token left=tokens.get(open);
                if(left.is("{")&&token.is("}")||left.is("(")&&token.is(")")||left.is("[")&&token.is("]")){left.match=index;token.match=open;}
            }
        }
        Deque<Token> braces=new ArrayDeque<>();Token previous=null;
        for(int index=0;index<tokens.size();index++){
            Token token=tokens.get(index);if(token.comment)continue;
            if(token.is("{")&&previous!=null){
                token.arrayBrace=previous.is("=")||previous.is("]")||!braces.isEmpty()&&braces.peek().arrayBrace&&(previous.is(",")||previous.is("{"));
                if(token.match>=0)tokens.get(token.match).arrayBrace=token.arrayBrace;
            }
            if(token.is("{"))braces.push(token);
            if(token.is("}")&&!braces.isEmpty())braces.pop();
            if(token.is("for")&&index+1<tokens.size()){
                Token header=tokens.get(index+1);
                for(int part=index+2;header.is("(")&&part<header.match;part++){
                    Token item=tokens.get(part);if(item.match>part)part=item.match;else if(item.is(";"))item.forSemicolon=true;
                }
            }
            if(token.is(")")&&index>=2&&token.match==index-2&&PRIMITIVES.contains(tokens.get(index-1).value)){
                token.castEnd=true;
                if(index+1<tokens.size()){Token operand=tokens.get(index+1);if(operand.is("-")||operand.is("+"))operand.unary=true;}
            }
            if(TYPE_DECLARATIONS.contains(token.value)&&(previous==null||!previous.is("."))){
                int body=index+1;
                while(body<tokens.size()&&!tokens.get(body).is("{")&&!tokens.get(body).is(";"))body++;
                if(body<tokens.size()&&tokens.get(body).is("{")&&tokens.get(body).match>body)classMembers(tokens,body,tokens.get(body).match);
            }
            if(braces.isEmpty()&&(token.is("package")||token.is("import"))){
                int end=index+1;while(end<tokens.size()&&!tokens.get(end).is(";"))end++;
                if(end+1<tokens.size()&&(token.is("package")||!tokens.get(end+1).is("import")))tokens.get(end+1).minBreaks=2;
            }
            previous=token;
        }
    }
    private static void classMembers(List<Token> tokens,int open,int close){
        int start=open+1;boolean previousSpaced=false;
        while(start<close){
            boolean spaced=false,assigned=false;int end=start;
            for(;end<close;end++){
                Token token=tokens.get(end);
                if(token.is("@")&&end+1<close&&!tokens.get(end+1).is("interface")&&!assigned){
                    int name=end+1;while(name+2<close&&tokens.get(name+1).is("."))name+=2;
                    if(name+1<close&&tokens.get(name+1).is("(")&&tokens.get(name+1).match>name+1)name=tokens.get(name+1).match;
                    if(name+1<close)tokens.get(name+1).minBreaks=1;
                    end=name;continue;
                }
                if(token.is("="))assigned=true;
                if(token.is("(")&&!assigned){spaced=true;token.parameterList=true;}
                if(token.is(";"))break;
                if(token.is("{")&&!assigned&&token.match>end){spaced=true;end=token.match;break;}
                if(token.match>end)end=token.match;
            }
            if(start>open+1&&(previousSpaced||spaced))tokens.get(start).minBreaks=2;
            previousSpaced=spaced;start=end+1;
        }
    }
    private static List<Token> lex(String source){
        // Unicode escapes are translated before Java recognizes comments and quotes.
        // Keep the complete input intact, including escapes inside comments/literals.
        if(hasUnicodeEscapes(source))return null;
        List<Token> tokens=new ArrayList<>();int size=source.length();
        for(int at=0;at<size;){
            char c=source.charAt(at);if(Character.isWhitespace(c)){at++;continue;}
            int start=at++;boolean comment=false,line=false,literal=false;
            if(c=='/'&&at<size&&(source.charAt(at)=='/'||source.charAt(at)=='*')){
                comment=true;line=source.charAt(at++)=='/';
                if(line){while(at<size&&source.charAt(at)!='\n'&&source.charAt(at)!='\r')at++;}
                else{int end=source.indexOf("*/",at);at=end<0?size:end+2;}
            }else if(c=='"'||c=='\''){
                literal=true;boolean block=c=='"'&&source.startsWith("\"\"\"",start);if(block)at=start+3;
                while(at<size){char next=source.charAt(at++);if(next=='\\'&&at<size){at++;continue;}
                    if(block){if(next=='"'&&source.startsWith("\"\"\"",at-1)){at+=2;break;}}
                    else if(next==c||next=='\n'||next=='\r')break;
                }
            }else if(source.startsWith("non-sealed",start)&&(start+10==size||!Character.isJavaIdentifierPart(source.codePointAt(start+10)))){
                // This contextual keyword must stay contiguous even in a whitespace-only edit.
                at=start+10;
            }else if(Character.isJavaIdentifierStart(source.codePointAt(start))){
                at=start+Character.charCount(source.codePointAt(start));
                while(at<size&&Character.isJavaIdentifierPart(source.codePointAt(at)))at+=Character.charCount(source.codePointAt(at));
            }else if(Character.isDigit(c)||c=='.'&&at<size&&Character.isDigit(source.charAt(at))){
                while(at<size){char next=source.charAt(at),previous=source.charAt(at-1);
                    if(Character.isLetterOrDigit(next)||next=='_'||next=='.'||(next=='+'||next=='-')&&"eEpP".indexOf(previous)>=0)at++;else break;
                }
            }else for(String operator:OPERATORS)if(source.startsWith(operator,start)){at=start+operator.length();break;}
            tokens.add(new Token(source,start,at,comment,line,literal));
        }
        return tokens;
    }
    static boolean hasUnicodeEscapes(String source){
        for(int at=source.indexOf("\\u");at>=0;at=source.indexOf("\\u",at+2)){
            int end=at+2;while(end<source.length()&&source.charAt(end)=='u')end++;
            if(end+4<=source.length()){boolean hex=true;for(int i=end;i<end+4;i++)if(Character.digit(source.charAt(i),16)<0)hex=false;if(hex)return true;}
        }
        return false;
    }
}
