// Only the selected game's process tree is included in the loopback stream.
#define _WIN32_WINNT 0x0A00
#include <windows.h>
#include <mmdeviceapi.h>
#include <audioclient.h>
#include <fcntl.h>
#include <io.h>
#include <cstdio>
#include <cstdlib>
#include <vector>

struct Completion final : IActivateAudioInterfaceCompletionHandler {
    LONG refs = 1;
    HANDLE ready = CreateEventW(nullptr, FALSE, FALSE, nullptr);
    IAudioClient *client = nullptr;
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID id,void **out) override {
        if (!out) return E_POINTER;
        *out=nullptr;
        if(id!=__uuidof(IUnknown) && id!=__uuidof(IAgileObject)
            && id!=__uuidof(IActivateAudioInterfaceCompletionHandler)) return E_NOINTERFACE;
        *out=static_cast<IActivateAudioInterfaceCompletionHandler*>(this);
        AddRef();
        return S_OK;
    }
    ULONG STDMETHODCALLTYPE AddRef() override {return InterlockedIncrement(&refs);}
    ULONG STDMETHODCALLTYPE Release() override {return InterlockedDecrement(&refs);}
    HRESULT STDMETHODCALLTYPE ActivateCompleted(IActivateAudioInterfaceAsyncOperation *op) override {
        HRESULT status;
        IUnknown *obj = nullptr;
        if(SUCCEEDED(op->GetActivateResult(&status,&obj)) && SUCCEEDED(status) && obj){
            obj->QueryInterface(__uuidof(IAudioClient),reinterpret_cast<void**>(&client));
            obj->Release();
        }
        SetEvent(ready);
        return S_OK;
    }
};

int main(int argc,char **argv) {
    if(argc!=2 || FAILED(CoInitializeEx(nullptr,COINIT_MULTITHREADED))) return 1;
    // Binary layout of AUDIOCLIENT_ACTIVATION_PARAMS for process loopback.
    struct {DWORD type,pid,mode;} params={1,static_cast<DWORD>(strtoul(argv[1],nullptr,10)),0};
    if(!params.pid)return 1;
    PROPVARIANT blob={};
    blob.vt=VT_BLOB;
    blob.blob.cbSize=sizeof(params);
    blob.blob.pBlobData=reinterpret_cast<BYTE*>(&params);
    Completion handler;
    IActivateAudioInterfaceAsyncOperation *op=nullptr;
    auto activate=reinterpret_cast<decltype(&ActivateAudioInterfaceAsync)>(
        GetProcAddress(LoadLibraryW(L"Mmdevapi.dll"),"ActivateAudioInterfaceAsync"));
    if(!activate || FAILED(activate(L"VAD\\Process_Loopback",__uuidof(IAudioClient),&blob,&handler,&op)))return 2;
    if(WaitForSingleObject(handler.ready,4000)!=WAIT_OBJECT_0 || !handler.client)return 3;
    op->Release();
    auto client=handler.client;
    WAVEFORMATEX fmt={WAVE_FORMAT_PCM,2,48000,192000,4,16,0};
    DWORD flags=AUDCLNT_STREAMFLAGS_LOOPBACK|AUDCLNT_STREAMFLAGS_AUTOCONVERTPCM|AUDCLNT_STREAMFLAGS_EVENTCALLBACK;
    if(FAILED(client->Initialize(AUDCLNT_SHAREMODE_SHARED,flags,200000,0,&fmt,nullptr)))return 4;
    HANDLE event=CreateEventW(nullptr,FALSE,FALSE,nullptr);
    IAudioCaptureClient *audio=nullptr;
    if(FAILED(client->SetEventHandle(event)) || FAILED(client->GetService(__uuidof(IAudioCaptureClient),
        reinterpret_cast<void**>(&audio))) || FAILED(client->Start()))return 5;
    _setmode(_fileno(stdout),_O_BINARY);
    setvbuf(stdout,nullptr,_IONBF,0);
    while(WaitForSingleObject(event,3000)==WAIT_OBJECT_0){
        UINT32 count;
        while(SUCCEEDED(audio->GetNextPacketSize(&count)) && count) {
            BYTE *data; DWORD status;
            if(FAILED(audio->GetBuffer(&data,&count,&status,nullptr,nullptr)))return 6;
            std::vector<BYTE> silent;
            if(status&AUDCLNT_BUFFERFLAGS_SILENT){silent.resize(count*4);data=silent.data();}
            if(fwrite(data,4,count,stdout)!=count)return 7;
            audio->ReleaseBuffer(count);
        }
    }
    client->Stop();audio->Release();client->Release();return 0;
}
