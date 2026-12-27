import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Random;
import javax.imageio.ImageIO;

// Original pixel scenery for the navigation menu. Island maps use survey data instead.
class HarbourArt {
 static final BufferedImage img = new BufferedImage(360,84,BufferedImage.TYPE_INT_RGB);
 static final Graphics2D g=img.createGraphics();
 static final Random rand=new Random(281);
 static void rect(int color,int x,int y,int w,int h) {g.setColor(new Color(color));g.fillRect(x,y,w,h);}
 static void line(int color,int x,int y,int X,int Y){g.setColor(new Color(color));g.drawLine(x,y,X,Y);}
 static void poly(int color,int... coords) {
   var p=new Polygon();
   for(int i=0;i<coords.length;i+=2)p.addPoint(coords[i],coords[i+1]);
   g.setColor(new Color(color)); g.fillPolygon(p);
 }
 static void pine(int x,int y,int h){
   rect(0x102e3e,x-1,y-h,2,h);
   for(int i=2;i<h-1;i+=3) {
     int w=1+i/5;
     poly(0x0b3542,x,y-h+i-5,x-w,y-h+i+2,x+w,y-h+i+2);
     line(0x248073,x-w,y-h+i+1,x,y-h+i-4);
   }
 }
 public static void main(String[] args)throws Exception{
   g.setPaint(new GradientPaint(0,0,new Color(0x103554),0,49,new Color(0x55c6bf)));g.fillRect(0,0,360,56);
   g.setPaint(new RadialGradientPaint(240,45,95,new float[]{0,.32f,.78f,1},new Color[]{new Color(0xffd184),new Color(0xe59a73),new Color(0x275674),new Color(0,true)}));g.fillRect(0,0,360,56);
   for(int i=0;i<65;i++)rect(0x88c8d3,rand.nextInt(358),rand.nextInt(34),1,1);
   g.setColor(new Color(0xffecad));g.fillOval(227,25,26,26);
   for(int i=0;i<24;i++) {
     int x=133+rand.nextInt(215),y=9+rand.nextInt(29);
     rect(y<24?0x558195:0xf9bd85,x,y,rand.nextInt(20)+5,1);
   }
   for(int x=0;x<360;x++) {
     int y=(int)(43+5*Math.sin(x*.068)+3*Math.sin(x*.119)+1.2*Math.sin(x*.59));
     if(x>210 && x<263)y+=8;
     rect(0x37536b,x,y,1,55-y);
     y=(int)(49+4*Math.sin(x*.052)+1.5*Math.sin(x*.36));
     rect(0x153b51,x,y,1,56-y);
   }
   g.setPaint(new GradientPaint(0,54,new Color(0x238da1),0,84,new Color(0x092e4c)));g.fillRect(0,54,360,30);
   for(int i=0;i<330;i++){
     int x=rand.nextInt(360),y=54+rand.nextInt(30);
     rect((i%3==0?0x4ababa:0x165876),x,y,1+rand.nextInt(8),1);
   }
   for(int i=0;i<64;i++){
     int y=54+rand.nextInt(25);rect(i%3==0?0xffefb7:0xffae6d,228+rand.nextInt(20),y,rand.nextInt(10)+1,1);
   }
   poly(0x0d293e,248,62,264,52,272,46,285,45,290,39,306,39,315,44,327,43,344,52,360,52,360,65,278,65);
   poly(0x1f5b5b,251,61,266,52,273,46,288,44,292,40,306,40,312,44,290,48,282,54,273,54,268,60);
   line(0xffc270,261,55,274,46);line(0xc3ca82,274,46,288,44);
   for(int i=0;i<11;i++){int x=310+i*5;pine(x,46+(x-310)/5,17+rand.nextInt(22));}
   pine(277,46,15);pine(269,51,12);
   poly(0xfde5b0,290,41,293,18,301,18,304,41);
   poly(0xc35542,292,31,293,26,302,26,303,31);
   poly(0x8a6860,298,18,301,18,304,41,299,41);
   rect(0x14283b,295,35,3,6);rect(0x12283b,289,17,16,2);
   rect(0x12283b,291,10,12,7);rect(0xffdf70,293,11,8,5);rect(0xfff9cd,294,12,3,3);
   poly(0x913a32,288,10,297,4,306,10);line(0xff9150,289,9,297,4);rect(0x12283b,297,2,1,4);
   rect(0xe9ba87,306,38,10,7);poly(0x9a4134,303,39,311,32,319,39);rect(0xffed86,308,40,2,2);
   for(int i=0;i<14;i++)rect(0x55cfbf,250+rand.nextInt(98),64+rand.nextInt(3),rand.nextInt(10)+2,1);
   poly(0x0a283a,171,66,196,66,191,70,176,70);
   line(0x112f40,184,45,184,66);
   poly(0xffefd0,183,46,183,64,171,64);poly(0xffaf64,186,51,195,64,186,64);
   for(int x:new int[]{194,205,214}){int y=18+(x%7);line(0x0b2838,x-3,y,x,y+2);line(0x0b2838,x,y+2,x+3,y-1);}
   g.setPaint(new GradientPaint(10,0,new Color(0x081d32),189,0,new Color(0,true))); g.fillRect(0,0,200,84);
   for(int i=0;i<28;i++) rect(0x678794,rand.nextInt(145),rand.nextInt(80),1,1);
   ImageIO.write(img,"PNG",new File(args[0]));
 }
}