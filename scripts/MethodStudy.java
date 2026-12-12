import java.util.*;
import java.util.zip.ZipFile;
import java.nio.file.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;

public class MethodStudy {
    // Read only the study's XLSX layout. Never execute spreadsheet formulas.
    static List<String[]> rows(String file, int sheet) throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var parser = factory.newDocumentBuilder();
        var strings = new ArrayList<String>();
        var result = new ArrayList<String[]>();
        try (var zip = new ZipFile(file)) {
            var shared = zip.getEntry("xl/sharedStrings.xml");
            if (shared != null) {
                var list = parser.parse(zip.getInputStream(shared)).getElementsByTagName("si");
                for (int i=0; i<list.getLength(); i++) strings.add(list.item(i).getTextContent());
            }
            var xml = zip.getEntry("xl/worksheets/sheet"+sheet+".xml");
            var lines = parser.parse(zip.getInputStream(xml)).getElementsByTagName("row");
            for (int i=1; i<lines.getLength(); i++) {
                String[] row = new String[10];
                Arrays.fill(row, "");
                var cells = ((Element)lines.item(i)).getElementsByTagName("c");
                for (int j=0; j<cells.getLength(); j++) {
                    var cell = (Element)cells.item(j);
                    String ref = cell.getAttribute("r");
                    if (!ref.matches("[A-J][0-9]+")) continue;
                    String type = cell.getAttribute("t");
                    var value = cell.getElementsByTagName(type.equals("inlineStr") ? "is" : "v").item(0);
                    if (value == null) continue;
                    String text = value.getTextContent().strip();
                    row[ref.charAt(0)-'A'] = type.equals("s") ? strings.get(Integer.parseInt(text)) : text;
                }
                result.add(row);
            }
        }
        return result;
    }

    static String normalize(String name) {
        return name.replace("_","").toLowerCase(Locale.ROOT);
    }
    static Set<String> words(String name) {
        String spaced = name.replaceAll("([A-Z]+)([A-Z][a-z])","$1_$2")
                            .replaceAll("([a-z0-9])([A-Z])","$1_$2");
        var set = new LinkedHashSet<>(Arrays.asList(spaced.toLowerCase(Locale.ROOT).split("_+")));
        set.remove("");
        return set;
    }
    record Score(int em, double f1) {}
    static Score score(String original, String prediction) {
        if (normalize(original).isEmpty() || normalize(prediction).isEmpty())
            throw new IllegalArgumentException("Missing name");
        if (normalize(original).equals(normalize(prediction))) return new Score(1,1);
        var a = words(original);
        var b = words(prediction);
        int total = a.size()+b.size();
        a.retainAll(b);
        return new Score(0, 2.0*a.size()/total);
    }
    static void check(boolean ok, String id) {
        if (!ok) throw new IllegalArgumentException("Check workbook data at "+id);
    }
    static class Stats {
        int n, matches;
        double f1, ratings;
        void add(Score score, double mean) {
            n++; matches+=score.em(); f1+=score.f1(); ratings+=mean;
        }
    }
    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        if (args.length==2) {
            var s = score(args[0], args[1]);
            System.out.printf("%s vs %s%nEM = %d   F1 = %.4f%n",words(args[0]),words(args[1]),s.em(),s.f1());
            return;
        }
        check(args.length==0,"usage: MethodStudy.java [original prediction]");
        String book = "evaluation/Method_Review_Rated.xlsx";
        var reviews = new HashMap<String,String[]>();
        for (var row : rows(book,1)) {
            if (row[0].isEmpty()) continue;
            check(reviews.put(row[0],row)==null,row[0]);
        }
        var key = new HashMap<String,String>();
        for (var row : rows(book,3)) {
            if (!row[0].matches("R[0-9]+")) continue;
            check(Set.of("With comments","Without comments").contains(row[5]),row[0]);
            String k = row[2]+":"+row[3]+":"+row[5];
            check(key.put(k,row[0])==null,k);
        }
        var reference = new HashMap<String,String[]>();
        for (var row : rows(book,2))
            if (row[0].matches("[JP][0-9]+")) check(reference.put(row[0],row)==null,row[0]);
        var stats = new LinkedHashMap<String,Stats>();
        var csv = new StringBuilder("ID,Language,Condition,Original,Prediction,EM,F1,ReviewID,MeanRating\n");
        int differences=0;
        for (var row : rows("dataset/CCSW325_Method_Dataset.xlsx",1)) {
            String id=row[0], lang=row[1], original=row[2];
            var ref=reference.remove(id);
            check(ref!=null && lang.equals(ref[1]) && original.equals(ref[2]),id);
            for (int i=0;i<2;i++) {
                String condition = i==0 ? "With comments" : "Without comments";
                String prediction = row[6+i];
                var score = score(original,prediction);
                String rid = key.remove(lang+":"+original+":"+condition);
                var review = reviews.remove(rid);
                check(review!=null && lang.equals(review[1]) && prediction.equals(review[3])
                      && prediction.equals(ref[3+i]),id+" "+condition);
                double sum=0;
                for (int col=4;col<=8;col++) {
                    check(review[col].matches("[123]"),rid);
                    sum+=Integer.parseInt(review[col]);
                }
                double mean=sum/5;
                // Cached workbook scores are optional cross-checks, never inputs.
                if ((!ref[5+i].isEmpty() && Double.parseDouble(ref[5+i])!=score.em()) ||
                    (!ref[7+i].isEmpty() && Math.abs(Double.parseDouble(ref[7+i])-score.f1())>1e-6)) {
                    System.err.println("Score differs from workbook: "+id+" "+condition);
                    differences++;
                }
                for (String group : List.of(lang,"All"))
                    stats.computeIfAbsent(group+" / "+condition,k->new Stats()).add(score,mean);
                csv.append(String.format("%s,%s,%s,%s,%s,%d,%.8f,%s,%.2f%n",
                    id,lang,condition,original,prediction,score.em(),score.f1(),rid,mean));
            }
        }
        check(reference.isEmpty() && reviews.isEmpty() && key.isEmpty() && stats.size()==6,"unmatched rows");
        System.out.printf("%-27s %3s %9s %8s %8s%n","Group","N","EM","F1","Rating");
        stats.forEach((label,s)->System.out.printf("%-27s %3d %8.2f%% %8.4f %8.4f%n",
            label,s.n,100.0*s.matches/s.n,s.f1/s.n,s.ratings/s.n));
        Files.writeString(Path.of("method_scores.csv"),csv);
        System.out.println("Workbook score differences: "+differences+" | Output: method_scores.csv");
    }
}
