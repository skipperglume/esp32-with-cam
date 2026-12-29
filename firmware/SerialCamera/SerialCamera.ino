// Use the same camera controls and SNAP protocol at a higher serial rate.
// The host requests one JPEG at a time to avoid buffering stale video.
#define EYE_BAUD 921600
#define EYE_NAME "SerialCamera 1"
#include "../EyeUSB/EyeUSB.ino"
