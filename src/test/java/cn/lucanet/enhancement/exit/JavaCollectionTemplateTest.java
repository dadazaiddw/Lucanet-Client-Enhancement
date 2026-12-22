package cn.lucanet.enhancement.exit;

public final class JavaCollectionTemplateTest {
    public static void main(String[] args){
        expect("test.lnlist|","List<String>","test = getTest();");
        expect("test.lnlist.Date.clear|","List<Date>","test = getTest();\ntest.clear();");
        expect("test.lnlist.String.f.clear|","List<String>","test = getTest();\ntest.clear();",true);
        expect("test.lnlist.String.clear.f|","List<String>","test = getTest();\ntest.clear();",true);
        expect("test.lnlist.String.nf.clear|","List<String>","List<String> test = getTest();\ntest.clear();",false);
        expect("test.lnlist.String.clear.nf|","List<String>","List<String> test = getTest();\ntest.clear();",false);
        expect("test.lnlist.nf|","List<String>","List<String> test = getTest();",false);
        expect("test.lnset.nf.clear|","Set<String>","Set<String> test = getTest();\ntest.clear();",false);
        expect("test.lnmap.nf|","Map<String,String>","Map<String,String> test = getTest();",false);
        expect("test.lnmap.Date.List<String>.nf.clear|","Map<Date,List<String>>","Map<Date,List<String>> test = getTest();\ntest.clear();",false);
        expect("test.lnset.clear(|)","Set<String>","test = getTest();\ntest.clear();");
        expect("names.lnset.Date|;","Set<Date>","names = getNames();");
        expect("byName.lnmap;|","Map<String,String>","byName = getByName();");
        expect("k.lnmap.Date|","Map<Date,String>","k = getK();");
        expect("test.lnmap.Date.List<String>.clear()|","Map<Date,List<String>>","test = getTest();\ntest.clear();");
        expect("test.lnmap.String.Map<Date, List<String>>|","Map<String,Map<Date, List<String>>>","test = getTest();");
        expect("start();\r\n\ttest.lnlist.clear|; // keep\r\nend();","List<String>","start();\r\n\ttest = getTest();\r\n\ttest.clear(); // keep\r\nend();");
        suggest("test.|","lnlist","lnset","lnmap");
        suggest("  test.ln|; // keep","lnlist","lnset","lnmap");
        suggest("test.lnli|","lnlist");
        suggest("test.lnset.Date.cl|","clear");
        suggest("test.lnmap.LocalDate.List<BigDecimal>|","lnmap.LocalDate.List<BigDecimal>","lnmap.LocalDate.List<BigDecimal>.f","lnmap.LocalDate.List<BigDecimal>.nf","lnmap.LocalDate.List<BigDecimal>.clear");
        suggest("test.lnmap.LocalDate.List<BigDecimal>.clear()|","lnmap.LocalDate.List<BigDecimal>.clear()","lnmap.LocalDate.List<BigDecimal>.clear().f","lnmap.LocalDate.List<BigDecimal>.clear().nf");
        suggest("test.lnlist.f|","lnlist.f","lnlist.f.clear");
        suggest("test.lnlist.nf|","lnlist.nf","lnlist.nf.clear");
        String typeSource="test.lnlist.Date";
        var typeRows=JavaCollectionTemplate.suggestions(typeSource,typeSource.length());
        if(!JavaCollectionTemplate.completingType(typeRows))throw new AssertionError(typeRows);
        var completedTypes=JavaCollectionTemplate.typeSuggestions(typeSource,typeSource.length(),"Date",typeRows,
                java.util.List.of(java.util.Map.of("name","Date"),java.util.Map.of("name","DateTime")));
        for(var row:typeRows)if(!Boolean.parseBoolean(row.get("collectionType")))completedTypes.add(row);
        if(completedTypes.size()!=5)throw new AssertionError(completedTypes);
        var missingTypes=JavaCollectionTemplate.typeSuggestions(typeSource,typeSource.length(),"Date",typeRows,java.util.List.of());
        for(var row:typeRows)if(!Boolean.parseBoolean(row.get("collectionType")))missingTypes.add(row);
        if(missingTypes.size()!=4)throw new AssertionError(missingTypes);
        suggest("test.lnlist| + 1");
        suggest("obj.test.ln|");
        suggest("// test.ln|");
        suggest("/*\n test.ln|");
        suggest("String s = \"test.ln|\"");
        String sample="schedule.lnmap.YearMonth.Map<String,List<? extends BigDecimal[]>>.clear";
        JavaCollectionTemplate template=JavaCollectionTemplate.parse(sample,sample.length());
        if(!template.typeNames.equals(java.util.Set.of("YearMonth","Map","String","List","BigDecimal")))throw new AssertionError(template.typeNames);
        for(String bad:new String[]{"// x.lnlist","obj.x.lnlist","/*\n x.lnset","\"\"\"\n x.lnmap","a = x.lnlist","class.lnlist","x.lnlist2","x.lnlist.clear.Date","x.lnlist.int","x.lnset.String.Date","x.lnmap.String.Date.Double","x.lnmap.String.List<>","x.lnlist.Date;doSomething()","x.lnlist.String>","x.lnmap..Date","x.lnset.clear(42)","x.lnmap.Date.nf.List","x.lnmap.nf.Date","x.lnmap.f.Date","x.lnlist.Date.f.nf","x.lnmap.Date.clear.clear"}){
            try{
                if(JavaCollectionTemplate.parse(bad,bad.length())!=null)throw new AssertionError(bad);
            }catch(IllegalArgumentException invalid){}
        }
        System.out.println("PASS Lucanet collection shorthand and statement boundaries");
    }
    private static void suggest(String input,String... expected){
        String source=input.replace("|","");
        int at=input.indexOf('|');
        var rows=JavaCollectionTemplate.suggestions(source,at);
        if(rows.size()!=expected.length)throw new AssertionError(input+" "+rows);
        for(int i=0;i<expected.length;i++){
            var row=rows.get(i);
            var template=JavaCollectionTemplate.parse(source,at,row.get("collection"));
            if(!expected[i].equals(row.get("name"))||!row.get("insert").equals(template.insert)
                    ||template.end!=at+(source.startsWith(";",at)?1:0))throw new AssertionError(input+" "+row);
        }
    }
    private static void expect(String input,String type,String expected){
        expect(input,type,expected,true);
    }
    private static void expect(String input,String type,String expected,boolean addField){
        String source=input.replace("|","");
        JavaCollectionTemplate t=JavaCollectionTemplate.parse(source,input.indexOf('|'));
        if(t==null||!type.equals(t.type)||t.addField!=addField||!expected.equals(source.substring(0,t.start)+t.insert+source.substring(t.end)))throw new AssertionError(input);
    }
}
