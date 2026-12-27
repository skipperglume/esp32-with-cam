// TimingRTOS for the original dual-core ESP32-EYE. No peripheral wiring needed.
#include <Arduino.h>
#include "experiment.h"
#include <esp_timer.h>
#include <freertos/timers.h>
#include <atomic>

Config cfg;
QueueHandle_t samples, traceQueue;
SemaphoreHandle_t pulse, available, guard;
TimerHandle_t softwareTimer;
esp_timer_handle_t preciseTimer;
hw_timer_t *hardwareTimer;
TaskHandle_t tasks[3];
std::atomic<bool> running(false);
std::atomic<unsigned> finished(0);
int64_t epoch;
uint32_t interval;
bool active=false;
uint32_t lastReport;

// Only small records cross cores. The Arduino loop is the only serial writer.
struct Trace {
  char kind;
  uint32_t seq, t, a;
  int32_t b;
  int depth;
  float value;
};
struct Stats {
  uint32_t generated=0, processed=0, dropped=0, skipped=0, missed=0;
  uint32_t lost=0, maxJitter=0, highWater=0, loadBlocks=0;
  uint64_t sumJitter=0;
  unsigned stack[3]={};
} stats;
portMUX_TYPE mux = portMUX_INITIALIZER_UNLOCKED;

uint32_t nowUs() { return uint32_t(esp_timer_get_time()-epoch); }

void traceSample(Trace row) {
  if (xQueueSend(traceQueue, &row, 0) != pdTRUE) {
    portENTER_CRITICAL(&mux);
    ++stats.lost;
    portEXIT_CRITICAL(&mux);
  }
}

// Timer callbacks only wake a task. A permanent binary semaphore merges pending pulses.
void softwareTick(TimerHandle_t) { xSemaphoreGive(pulse); }
void preciseTick(void *) { xSemaphoreGive(pulse); }
void IRAM_ATTR hardwareTick() {
  BaseType_t wake=pdFALSE;
  xSemaphoreGiveFromISR(pulse, &wake);
  if (wake) portYIELD_FROM_ISR();
}

void done(unsigned index) {
  unsigned stack=uxTaskGetStackHighWaterMark(nullptr);
  portENTER_CRITICAL(&mux);
  stats.stack[index]=stack;
  portEXIT_CRITICAL(&mux);
  finished.fetch_add(1);
  vTaskDelete(nullptr);
}

// A full queue either blocks the producer, drops the new sample or evicts the oldest.
// A short mutex makes replacement atomic relative to the consumer.
bool enqueueSample(const Sample &s, bool &dropped) {
  dropped=false;
  if (cfg.policy==0) {
    while (running) {
      if (xQueueSend(samples,&s,pdMS_TO_TICKS(5))==pdTRUE) return true;
    }
    return false;
  }
  xSemaphoreTake(guard,portMAX_DELAY);
  if (!uxQueueSpacesAvailable(samples)) {
    dropped=true;
    if (cfg.policy==1) {
      xSemaphoreGive(guard);
      return true;
    }
    Sample old;
    xQueueReceive(samples,&old,0);
  }
  xQueueSend(samples,&s,0);
  xSemaphoreGive(guard);
  xSemaphoreGive(available);
  return true;
}

void produce(void *) {
  ulTaskNotifyTake(pdTRUE,portMAX_DELAY);
  TickType_t tick=xTaskGetTickCount();
  uint32_t seq=0, prev=0, due=interval, seed=7;
  while (running) {
    if (cfg.clock==0) delay(cfg.period);
    else if (cfg.clock==1) { vTaskDelayUntil(&tick,pdMS_TO_TICKS(cfg.period)); }
    else if (!xSemaphoreTake(pulse,pdMS_TO_TICKS(50))) continue;
    if (!running) break;
    uint32_t t=nowUs();
    // Absolute clocks skip old releases. Relative delay retains cumulative drift.
    uint32_t skip=(cfg.clock && t>due) ? (t-due)/interval : 0;
    due+=skip*interval;
    if (cfg.clock==1) tick+=skip*pdMS_TO_TICKS(cfg.period);
    int32_t jitter=seq ? int32_t(t-prev)-int32_t(interval) : 0;
    prev=t;
    seed=1664525U*seed+1013904223U;
    float noise=cfg.noise*(2.0f*(seed>>8)/16777216.0f-1);
    float x=cfg.amplitude*sin(6.283185307179586*cfg.hz10*t/1e7)+noise;
    Sample s={++seq,due,t,x};
    if (cfg.producerWork) vTaskDelay(pdMS_TO_TICKS(cfg.producerWork));
    bool dropped;
    if (!running || !enqueueSample(s,dropped)) break;
    int depth=uxQueueMessagesWaiting(samples);
    unsigned magnitude=abs(jitter);
    portENTER_CRITICAL(&mux);
    ++stats.generated;
    stats.skipped+=skip;
    stats.dropped+=dropped;
    stats.sumJitter+=magnitude;
    if (magnitude>stats.maxJitter) stats.maxJitter=magnitude;
    if (unsigned(depth)>stats.highWater) stats.highWater=depth;
    portEXIT_CRITICAL(&mux);
    traceSample({'P',seq,t,due,jitter,depth,x});
    due+=interval;
  }
  done(0);
}

void consume(void *) {
  ulTaskNotifyTake(pdTRUE,portMAX_DELAY);
  Filter filter;
  volatile uint32_t work=1;
  unsigned burst=0;
  while (running) {
    Sample s;
    if (cfg.policy==0) {
      if (!xQueueReceive(samples,&s,pdMS_TO_TICKS(20))) continue;
    } else {
      xSemaphoreTake(guard,portMAX_DELAY);
      bool got=xQueueReceive(samples,&s,0);
      xSemaphoreGive(guard);
      if (!got) {
        xSemaphoreTake(available,pdMS_TO_TICKS(20));
        continue;
      }
    }
    uint32_t start=nowUs();
    float y=filter.process(s.value,cfg);
    for (int i=0;i<cfg.iterations;++i) work=work*1664525U+1013904223U;
    if (cfg.service) vTaskDelay(pdMS_TO_TICKS(cfg.service));
    uint32_t end=nowUs();
    bool late=end>s.due+cfg.deadline*1000U;
    portENTER_CRITICAL(&mux);
    ++stats.processed;
    stats.missed+=late;
    portEXIT_CRITICAL(&mux);
    traceSample({'C',s.seq,end,start-s.start,int32_t(end-start),late,y});
    if (!(++burst%16) && !cfg.service) vTaskDelay(1);
  }
  done(1);
}

void compete(void *) {
  ulTaskNotifyTake(pdTRUE,portMAX_DELAY);
  volatile uint32_t accumulator=0;
  while (running) {
    // Requested wall-time duty in 20 ms windows. Preemption reduces actual CPU time.
    int64_t until=esp_timer_get_time()+cfg.load*200;
    unsigned blocks=0;
    while (esp_timer_get_time()<until) {
      for (int i=0;i<256;++i) accumulator=accumulator*33+1;
      ++blocks;
    }
    portENTER_CRITICAL(&mux);
    stats.loadBlocks+=blocks;
    portEXIT_CRITICAL(&mux);
    vTaskDelay(pdMS_TO_TICKS(20-cfg.load/5));
  }
  done(2);
}

void report(const char *tag) {
  portENTER_CRITICAL(&mux);
  Stats s=stats;
  portEXIT_CRITICAL(&mux);
  Serial.printf("%s,%u,%u,%u,%u,%u,%u,%u,%llu,%u,%u,%u,%u,%u,%u,%u,%u\n",
    tag,nowUs(),s.generated,s.processed,s.dropped,s.skipped,s.missed,s.lost,
    (unsigned long long)s.sumJitter,s.maxJitter,uxQueueMessagesWaiting(samples),
    s.highWater,s.loadBlocks,ESP.getFreeHeap(),s.stack[0],s.stack[1],s.stack[2]);
}

void sendRows(int limit) {
  Trace r;
  while (limit-- && xQueueReceive(traceQueue,&r,0)) {
    Serial.printf("%c,%u,%u,%u,%d,%d,%.5g\n",r.kind,r.seq,r.t,r.a,r.b,r.depth,r.value);
  }
}

void stopRun() {
  running=false;
  if (softwareTimer) {
    xTimerDelete(softwareTimer,portMAX_DELAY);
    softwareTimer=nullptr;
  }
  if (preciseTimer) {
    esp_timer_stop(preciseTimer);
    esp_timer_delete(preciseTimer);
    preciseTimer=nullptr;
  }
  if (hardwareTimer) {
    timerAlarmDisable(hardwareTimer);
    timerDetachInterrupt(hardwareTimer);
    timerEnd(hardwareTimer);
    hardwareTimer=nullptr;
  }
  // Wait for all started tasks to finish using the queue before freeing it.
  unsigned count=0;
  for (auto &task : tasks) if (task) ++count;
  while (finished.load()<count) delay(1);
  sendRows(256);
  if (active) report("END");
  if (samples) vQueueDelete(samples);
  samples=nullptr;
  for (auto &task : tasks) task=nullptr;
  active=false;
}

bool startRun() {
  stats=Stats{};
  finished=0;
  interval=cfg.period*1000U;
  xSemaphoreTake(pulse,0);
  xSemaphoreTake(available,0);
  samples=xQueueCreate(cfg.capacity,sizeof(Sample));
  if (!samples) return false;
  const int cores[]={cfg.producerCore,cfg.consumerCore,cfg.loadCore};
  const int priorities[]={cfg.producerPriority,cfg.consumerPriority,cfg.loadPriority};
  TaskFunction_t functions[]={produce,consume,compete};
  const char *names[]={"generator","filter","load"};
  for (int i=0;i<3;++i) {
    if (xTaskCreatePinnedToCore(functions[i],names[i],4096,nullptr,priorities[i],
        &tasks[i],cores[i]==2 ? tskNO_AFFINITY : cores[i])!=pdPASS) {
      tasks[i]=nullptr;
      for (int j=0;j<i;++j) xTaskNotifyGive(tasks[j]);
      return false;
    }
  }
  bool ok=true;
  epoch=esp_timer_get_time();
  if (cfg.clock==2) {
    softwareTimer=xTimerCreate("sample",pdMS_TO_TICKS(cfg.period),pdTRUE,nullptr,softwareTick);
    ok=softwareTimer && xTimerStart(softwareTimer,0)==pdPASS;
  } else if (cfg.clock==3) {
    esp_timer_create_args_t args={};
    args.callback=preciseTick;
    args.name="sample";
    ok=esp_timer_create(&args,&preciseTimer)==ESP_OK &&
       esp_timer_start_periodic(preciseTimer,interval)==ESP_OK;
  } else if (cfg.clock==4) {
    hardwareTimer=timerBegin(0,80,true);
    ok=hardwareTimer!=nullptr;
    if (ok) {
      timerAttachInterrupt(hardwareTimer,hardwareTick,true);
      timerAlarmWrite(hardwareTimer,interval,true);
      timerAlarmEnable(hardwareTimer);
    }
  }
  running=ok;
  for (auto &task : tasks) xTaskNotifyGive(task);
  if (!ok) return false;
  active=true;
  lastReport=millis();
  Serial.println("BEGIN");
  return true;
}

void setup() {
  Serial.begin(921600);
  pulse=xSemaphoreCreateBinary();
  available=xSemaphoreCreateBinary();
  guard=xSemaphoreCreateMutex();
  traceQueue=xQueueCreate(256,sizeof(Trace));
  if (!pulse || !available || !guard || !traceQueue) {
    Serial.println("ERR allocation");
    for (;;) delay(1000);
  }
  vTaskPrioritySet(nullptr,6);
  Serial.println("TimingRTOS 1");
}

void command(const String &line) {
  if (line=="INFO") Serial.println(active ? "TimingRTOS 1 RUNNING" : "TimingRTOS 1 IDLE");
  else if (line=="STOP") {
    if (active) stopRun();
    else Serial.println("IDLE");
  } else if (line=="START" || line.startsWith("START ")) {
    if (active) { Serial.println("ERR busy"); return; }
    Config next;
    if (line.length()>5 && !next.parse(line.c_str()+6)) {
      Serial.println("ERR invalid settings");
      return;
    }
    cfg=next;
    if (!startRun()) {
      stopRun();
      Serial.println("ERR could not start tasks or timer");
    }
  } else Serial.println("ERR use INFO, START or STOP");
}

void loop() {
  static String input;
  while (Serial.available()) {
    char c=Serial.read();
    if (c=='\n') {
      input.trim();
      if (input.length()) command(input);
      input="";
    } else if (input.length()<192) input+=c;
    else input="INVALID";
  }
  if (active) {
    if (nowUs()>=cfg.duration*1000000U) stopRun();
    else {
      sendRows(24);
      if (millis()-lastReport>=500) {
        report("STAT");
        lastReport=millis();
      }
    }
  }
  delay(1);
}
