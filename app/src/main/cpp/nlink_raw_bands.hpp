// Read the uncompressed P6 spool that LibRaw produced for this export. Source is
// always full-size, already upright, in big-endian 16-bit linear RGB samples.
#pragma once
#include "nlink_export_color.hpp"
#include <cstdio>
#include <sys/stat.h>

namespace nlink_rawbands {
using nlink_color::check;
struct Spool {
    FILE* file=nullptr;
    off_t payload=0;
    int width=0,height=0;
    bool matrix=false;
    std::array<jfloat,9> camera{};
    std::array<jdouble,4> gain{};
    std::vector<jint> lut;
    std::vector<unsigned char> bytes;
    ~Spool(){if(file)std::fclose(file);}
    void open(const char* path,int expectedW,int expectedH){
        file=std::fopen(path,"rb");check(file,"open raw band spool");
        char magic[3]{};int maxval=0;
        check(std::fscanf(file,"%2s%d%d%d",magic,&width,&height,&maxval)==4&&
            magic[0]=='P'&&magic[1]=='6'&&maxval==65535&&width==expectedW&&height==expectedH&&
            width>0&&height>0&&width<=12000&&height<=12000&&int64_t(width)*height<=65000000,"raw band header");
        auto sep=std::fgetc(file);
        if(sep=='\r')sep=std::fgetc(file);
        check(sep=='\n'||sep==' '||sep=='\t',"raw band payload delimiter");
        payload=ftello(file);
        struct stat statBuf{};
        check(payload>0&&fstat(fileno(file),&statBuf)==0&&statBuf.st_size==payload+int64_t(width)*height*6,
            "raw band payload bounds");
    }
    void read(int top,nlink_color::LockedBitmap& b){
        #pragma clang fp contract(off)
        const int n=b.info.height;
        check(int(b.info.width)==width&&n>0&&n<=128&&top>=0&&top+n<=height,"raw band output bounds");
        auto size=size_t(width)*n*6;
        bytes.resize(size);
        check(fseeko(file,payload+int64_t(width)*top*6,SEEK_SET)==0&&fread(bytes.data(),1,size,file)==size,"raw band read");
        auto out=static_cast<uint32_t*>(b.data);
        constexpr double k=1.0/65535.0;
        for(size_t i=0;i<size/6;++i){
            auto p=bytes.data()+6*i;
            double v[3]={double((p[0]<<8)|p[1]),double((p[2]<<8)|p[3]),double((p[4]<<8)|p[5])};
            uint32_t word=0xff000000;
            for(int c=0;c<3;++c){
                float lin=matrix ? float((camera[3*c]*v[0]+camera[3*c+1]*v[1]+camera[3*c+2]*v[2])*k) : float(v[c]*k);
                auto s=std::clamp(double(lin)*gain[c]*gain[3],0.0,1.0)*65536.0;
                auto code=static_cast<unsigned>(s+.5);
                word|=uint32_t(lut[code])<<(8*c);
            }
            out[i]=word;
        }
    }
};
}