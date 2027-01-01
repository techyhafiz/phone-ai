package hafiz.secretary.phone;

import static org.junit.Assert.*;
import java.util.*;
import org.junit.Test;

/** Decision tests with supplied recognition results. These do not measure speech-to-text accuracy. */
public class NameResolverTest {
    @Test public void fiveHundredMarathiNamesHandleAgreementDisagreementAndAbstention() {
        String[] first=("सुमित मंगेश अरुण लता वसंत अदिती संगीता मनोज अक्षय धीरज "
                +"वैभव मीनाक्षी वंदना गीतांजली माधव शरद भारती सचिन विद्या शीतल "
                +"अभिजीत निकिता अंजली गणेश प्रवीण सुरेश रेखा सुनील रोहन स्मिता "
                +"शुभम सुमन राजेश रवींद्र निलेश प्रमोद महेश प्रिया आशा स्वाती "
                +"मोहन किशोर योगेश राधा गौरी रश्मी पूजा संदीप किरण धनंजय").split(" ");
        String[] last="देशमुख कुलकर्णी पाटील शिंदे जोशी गायकवाड जाधव देशपांडे चव्हाण पवार".split(" ");
        Set<String> seen=new HashSet<>();
        for (int i=0;i<first.length;i++) for (int j=0;j<last.length;j++) {
            String target=first[i]+" "+last[j],wrong=first[i]+" "+last[(j+1)%last.length];
            assertTrue(seen.add(target));
            var vocabulary=Collections.singletonList(target);
            assertEquals(target,target,NameResolver.resolve(target,target,null,vocabulary).accepted());
            assertEquals(target,target,NameResolver.resolve(target,"",new String[]{target},vocabulary).accepted());
            var dispute=NameResolver.resolve(target,wrong,new String[]{wrong},vocabulary);
            assertEquals(target,"",dispute.accepted());
            assertArrayEquals(target,new String[]{target,wrong},dispute.choices());
            var ambiguous=NameResolver.resolve(target,"",new String[]{target,wrong},vocabulary);
            assertEquals(target,"",ambiguous.accepted());
            assertArrayEquals(target,new String[]{target,wrong},ambiguous.choices());
            var noPrimary=NameResolver.resolve("",target,new String[]{target},vocabulary);
            assertEquals(target,"",noPrimary.accepted());
            assertArrayEquals(target,new String[]{target},noPrimary.choices());
            assertEquals(target,"",NameResolver.resolve(target,target,new String[]{wrong},vocabulary).accepted());
        }
        assertEquals(500,seen.size());
    }
    @Test public void vocabularyOnlySuppliesAlternatesAndNeverSelectsAnAmbiguousSpelling() {
        List<String> local=Arrays.asList("सीता","अविनाश","गणेश","सुमन");
        assertEquals("सीता",NameResolver.hint("सिता",local));
        assertEquals("गणेश",NameResolver.hint("गनेश",local));
        assertEquals("अविनाश",NameResolver.hint("अविनाष",local));
        assertEquals("",NameResolver.hint("सिता",Arrays.asList("सिमा","सिना")));
        assertEquals("",NameResolver.hint("राम",local));
        var tentative=NameResolver.resolve("","सिता",null,local);
        assertEquals("",tentative.accepted());
        assertArrayEquals(new String[]{"सिता","सीता"},tentative.choices());
        assertEquals(0,NameResolver.resolve("","",null,local).choices().length);
        assertArrayEquals(new String[]{"सिता","सीता"},
                NameResolver.resolve("","सिता",new String[]{"गीता","सीता"},local).choices());
        for (String command:new String[]{"रद्द करा","सही लावा","पाठवा","हॅलो","हो","नाही","delete","send","first"}) {
            var decision=NameResolver.resolve(command,command,new String[]{command},local);
            assertEquals(command,"",decision.accepted());
            assertEquals(command,0,decision.choices().length);
        }
    }
    @Test public void syntheticAudioCapturePreservesTheOriginalAndResetsAcrossFiveHundredWindows() {
        // 500 deterministic signal/noise profiles to check capture. They are not spoken recordings.
        Random rng=new Random(381);
        ShortAnswer capture=new ShortAnswer();
        byte[] frame=new byte[3200];
        for (int i=0;i<500;i++) {
            capture.clear();
            int voiced=2+i%7,frequency=115+i%190;
            for (int f=-2;f<voiced+8;f++) {
                for (int sample=0;sample<1600;sample++) {
                    double tone=f<0 || f>=voiced ? 0 : Math.sin(2*Math.PI*sample*frequency/16000)*(1900+i*8);
                    int s=(int)tone+rng.nextInt(400)-200;
                    frame[sample*2]=(byte)s;
                    frame[sample*2+1]=(byte)(s>>8);
                }
                assertEquals(f==voiced+7,capture.append(frame,800));
            }
            byte[] wav=capture.wav();
            assertNotNull(wav);
            assertEquals(44+(voiced+5)*3200,wav.length);
            if (i%25==0 && voiced<=7) {
                byte[] before=wav.clone();
                byte[] slower=ShortAnswer.slowerView(wav);
                assertNotNull(slower);
                assertTrue(slower.length>wav.length && slower.length<2*wav.length);
                assertArrayEquals(before,wav);
            }
        }
    }
}
