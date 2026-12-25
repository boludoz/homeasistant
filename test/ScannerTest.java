package com.casa.kiosk;
import com.sun.net.httpserver.HttpServer;
import java.net.*; import java.util.*;
public class ScannerTest {
  static HttpServer srv(String ip,int port,String body) throws Exception {
    HttpServer s=HttpServer.create(new InetSocketAddress(ip,port),0);
    s.createContext("/",x->{byte[] b=body.getBytes();x.sendResponseHeaders(200,b.length);x.getResponseBody().write(b);x.close();});
    s.start(); return s; }
  static void check(String n,Object want,Object got){ System.out.println((Objects.equals(want,got)?"OK   ":"FALLA ")+n+" -> "+got); if(!Objects.equals(want,got)) System.exit(1);}
  public static void main(String[] a) throws Exception {
    List<String> hosts=Arrays.asList("127.0.0.2","127.0.0.3","127.0.0.4");
    HttpServer other=srv("127.0.0.2",8123,"<title>Router</title>");
    ServerSocket mute=new ServerSocket(7000,5,InetAddress.getByName("127.0.0.3"));
    HttpServer h=srv("127.0.0.3",8123,"{\"name\":\"Home Assistant\"}");
    check("puerto habitual","http://127.0.0.3:8123",new Scanner(t->{}).scan(hosts)); h.stop(0);
    h=srv("127.0.0.3",47811,"{\"name\":\"Home Assistant\"}");
    long t=System.nanoTime();
    check("puerto raro","http://127.0.0.3:47811",new Scanner(x->{}).scan(hosts));
    System.out.println("     "+(System.nanoTime()-t)/1000000+" ms"); h.stop(0);
    check("no hay HA",null,new Scanner(x->{}).scan(hosts));
    List<String> r=Scanner.range(new byte[]{(byte)192,(byte)168,1,77},24);
    check("rango","254 192.168.1.1 192.168.1.254",r.size()+" "+r.get(0)+" "+r.get(253));
    System.exit(0);
  }
}
