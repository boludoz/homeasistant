package com.casa.kiosk;
public class MotionTest { public static void main(String[] a){
 int w=176,h=144; byte[] x=new byte[w*h*3/2],y=new byte[w*h*3/2]; java.util.Random r=new java.util.Random(1);
 for(int i=0;i<w*h;i++){x[i]=(byte)(140+r.nextInt(20));y[i]=(byte)(140+r.nextInt(20));}
 boolean noise=Motion.moved(Motion.grid(x,w,h),Motion.grid(y,w,h));
 for(int j=0;j<h;j++)for(int i=0;i<w/2;i++)y[j*w+i]=40;
 boolean hand=Motion.moved(Motion.grid(x,w,h),Motion.grid(y,w,h));
 System.out.println("ruido="+noise+" mano="+hand); if(noise||!hand)System.exit(1);}}
