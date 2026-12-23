#include <windows.h>
#include <bcrypt.h>
#include <stdio.h>
static int CALLBACK font(const LOGFONTA *l,const TEXTMETRICA *t,DWORD k,LPARAM p){(*(int*)p)++;return 1;}
int main(void){
    int n=0; LOGFONTA lf={0}; lf.lfCharSet=DEFAULT_CHARSET;
    HDC dc=CreateCompatibleDC(0); EnumFontFamiliesExA(dc,&lf,(FONTENUMPROCA)font,(LPARAM)&n,0);
    BCRYPT_ALG_HANDLE a; BCRYPT_HASH_HANDLE h; UCHAR d[32]; char hex[65];
    if (BCryptOpenAlgorithmProvider(&a,L"SHA256",0,0)) {puts("FAIL hash provider"); return 1;}
    BCryptCreateHash(a,&h,0,0,0,0,0); BCryptHashData(h,(PUCHAR)"abc",3,0); BCryptFinishHash(h,d,32,0);
    for(int i=0;i<32;i++) sprintf(hex+2*i,"%02x",d[i]);
    printf("fonts %d\nsha %s\nbits %d\n",n,hex,(int)sizeof(void*)*8); fflush(stdout);
    return (n>0 && !strcmp(hex,"ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"))?42:1;
}
