// Package router is the routing of Kanki's core: a rule only says which outbound an inbound goes to. The batch ping
// (XrayProbe.kt) needs no more, and upstream's router brings GeoIP, GeoSite, balancers, scripts and webhooks with it.
// build.sh puts this file in place of upstream's app/router.
package router

import (
	"bytes"
	"encoding/json"

	"github.com/xtls/xray-core/app/routing"
	"github.com/xtls/xray-core/common"
	"github.com/xtls/xray-core/common/errors"
)

// Rule sends the inbounds it names to one outbound.
type Rule struct {
	Type        string   `json:"type"`
	InboundTag  []string `json:"inboundTag"`
	OutboundTag string   `json:"outboundTag"`
}

// Router selects an outbound by the inbound of a request. Its zero value has no rules: everything takes the default outbound.
type Router struct {
	outbounds map[string]string
}

// New reads the "routing" part of a config. Anything this router cannot do is an error, never a rule that quietly does nothing.
func New(raw json.RawMessage) (*Router, error) {
	r := &Router{outbounds: make(map[string]string)}
	if len(raw) == 0 {
		return r, nil
	}
	var config struct {
		DomainStrategy string `json:"domainStrategy"`
		Rules          []Rule `json:"rules"`
	}
	d := json.NewDecoder(bytes.NewReader(raw))
	d.DisallowUnknownFields()
	if err := d.Decode(&config); err != nil {
		return nil, errors.New("routing: only rules from inboundTag to outboundTag are in this build").Base(err)
	}
	if s := config.DomainStrategy; s != "" && s != "AsIs" {
		return nil, errors.New("routing: domainStrategy ", s, " is not in this build")
	}
	for i, rule := range config.Rules {
		if len(rule.InboundTag) == 0 || rule.OutboundTag == "" {
			return nil, errors.New("routing: rule ", i, " needs an inboundTag and an outboundTag")
		}
		for _, tag := range rule.InboundTag {
			// the first rule that fits wins, as upstream
			if _, taken := r.outbounds[tag]; !taken {
				r.outbounds[tag] = rule.OutboundTag
			}
		}
	}
	return r, nil
}

// PickRoute implements the routing of the dispatcher; ErrNoClue is "no rule for this one".
func (r *Router) PickRoute(ctx routing.Context) (routing.Route, error) {
	tag, ok := r.outbounds[ctx.GetInboundTag()]
	if !ok {
		return nil, common.ErrNoClue
	}
	return &route{Context: ctx, outbound: tag}, nil
}

type route struct {
	routing.Context
	outbound string
}

func (r *route) GetOutboundGroupTags() []string { return nil }

func (r *route) GetOutboundTag() string { return r.outbound }

func (r *route) GetRuleTag() string { return "" }
