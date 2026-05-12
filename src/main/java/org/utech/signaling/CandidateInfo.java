package org.utech.signaling;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class CandidateInfo {
    public String foundation;
    public int component;
    public String transport;
    public long priority;
    public String ip;
    public int port;
    public String type;     // host | srflx | relay | prflx
    public String relAddr;
    public Integer relPort;
}
