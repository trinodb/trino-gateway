import { useCallback, useEffect, useRef, useState } from "react";
import styles from './cluster.module.scss';
import Locale from "../locales";
import { backendDeleteApi, backendSaveApi, backendUpdateApi, backendsApi } from "../api/webapp/cluster";
import { Button, ButtonGroup, Card, Form, Modal, Switch, Table, Tag, Toast, Typography } from "@douyinfe/semi-ui";
import Column from "@douyinfe/semi-ui/lib/es/table/Column";
import { FormApi } from "@douyinfe/semi-ui/lib/es/form";
import { Role, useAccessStore } from "../store";
import { BackendData } from "../types/cluster";
import { TagColor } from "@douyinfe/semi-ui/lib/es/tag";
import { AutoReloadSelector } from "./auto-reload";
import { useAutoReload } from "./use-auto-reload";

const AUTO_RELOAD_STORAGE_KEY = 'gateway-cluster-auto-reload';

export function Cluster() {
  const { Text } = Typography;
  const access = useAccessStore();
  const [backendData, setBackendData] = useState<BackendData[]>();
  const [visibleForm, setVisibleForm] = useState(false);
  const [formApi, setFormApi] = useState<FormApi<any>>();
  const [form, setForm] = useState<BackendData>();
  const [visibleDelete, setVisibleDelete] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<BackendData>();
  const requestSequenceRef = useRef(0);

  const list = useCallback(() => {
    const requestSequence = ++requestSequenceRef.current;
    return backendsApi({})
      .then(data => {
        if (requestSequence === requestSequenceRef.current) {
          setBackendData([...data].sort((a, b) => a.name.localeCompare(b.name)));
        }
      }).catch(() => { });
  }, []);

  const { intervalMilliseconds, updateIntervalMilliseconds } = useAutoReload(AUTO_RELOAD_STORAGE_KEY, list);

  useEffect(() => {
    list();
  }, [list]);

  const remove = () => {
    if (deleteTarget === undefined || deleting) return;
    setDeleting(true);
    backendDeleteApi({ name: deleteTarget.name })
      .then(() => {
        list();
        Toast.success(Locale.Cluster.Delete);
        setVisibleDelete(false);
      }).catch(() => { Toast.error(Locale.Cluster.ErrorDelete) })
      .finally(() => { setDeleting(false) });
  }

  const linkRender = (text: string) => {
    return (
      <Text link={{ href: text, target: '_blank' }} underline>{text}</Text>
    );
  }

  const switchRender = (text: boolean, record: BackendData) => {
    return (
      <SwitchRender text={text} record={record} list={list}></SwitchRender>
    );
  }

  const operateRender = (_text: any, record: BackendData) => {
    return (
      <ButtonGroup size={'default'}>
        <Button onClick={() => {
          setForm(record)
          setVisibleForm(true)
        }}>{Locale.UI.Edit}</Button>
        <Button onClick={() => {
          setDeleteTarget(record)
          setVisibleDelete(true)
        }}>{Locale.UI.Delete}</Button>
      </ButtonGroup>
    );
  }

  const tagsRender = (tags: string[]) => {
    if (!tags || tags.length === 0) return null;
    return (
      <>
        {tags.map((tag, index) => (
          <Tag key={`${index}-${tag}`} style={{ marginRight: 4, marginBottom: 2 }}>{tag}</Tag>
        ))}
      </>
    );
  }

  const statusRender = (text: string) => {
      let statusColor: TagColor;
      switch (text) {
          case 'HEALTHY':
              statusColor = 'green';
              break;
          case 'UNHEALTHY':
              statusColor = 'red';
              break;
          case 'PENDING':
              statusColor = 'yellow';
              break;
          case 'UNKNOWN':
              statusColor = 'white';
              break;
          default:
              //This should never happen, but just in case defaulting to UNKNOWN state setup as a safety net
              statusColor = 'white';
              break;
        }
        return <Tag color={statusColor}>{text}</Tag>;
    };

  return (
    <>
      <Card bordered={false} className={styles.card} bodyStyle={{ padding: '10px' }}>
        <div style={{ display: 'flex', justifyContent: 'flex-end', alignItems: 'center', marginBottom: 8 }}>
          <AutoReloadSelector
            intervalMilliseconds={intervalMilliseconds}
            onChange={updateIntervalMilliseconds}
            onRefresh={list}
          />
        </div>
        <Table dataSource={backendData} pagination={false} rowKey={"name"}>
          <Column title="Name" dataIndex="name" key="name"
            sorter={(a, b) => {
              if (!a || !b) return 0;
              return a.name.localeCompare(b.name)
            }} />
          <Column title="RoutingGroup" dataIndex="routingGroup" key="routingGroup"
            sorter={(a, b) => {
              if (!a || !b) return 0;
              return a.routingGroup.localeCompare(b.routingGroup)
            }}
            filters={
              [...new Set(backendData?.map(b => b.routingGroup))]
                .map(routingGroup => {
                  return {
                    text: routingGroup,
                    value: routingGroup
                  }
                })}
            onFilter={(value, record) => {
              if (!record) return false;
              return value === record.routingGroup
            }} />
          <Column title="ProxyToUrl" dataIndex="proxyTo" key="proxyTo" render={linkRender} />
          <Column title="ExternalUrl" dataIndex="externalUrl" key="externalUrl" render={linkRender} />
          <Column title="Tags" dataIndex="tags" key="tags" render={tagsRender} />
          <Column title="Queued" dataIndex="queued" key="queued" sorter={(a, b) => (!a || !b) ? 0 : a.queued - b.queued} />
          <Column title="Running" dataIndex="running" key="running" sorter={(a, b) => (!a || !b) ? 0 : a.running - b.running} />
          <Column title="Active" dataIndex="active" key="active" render={switchRender} />
          <Column title="Status" dataIndex="status" key="status" render={statusRender}/>
          {access.hasRole(Role.ADMIN) && (
            <Column title={<>
              <ButtonGroup size={'default'}>
                <Button onClick={() => {
                  setForm(undefined)
                  setVisibleForm(true)
                }}>{Locale.UI.Create}</Button>
              </ButtonGroup>
            </>} dataIndex="operate" key="operate" render={operateRender} />
          )}
        </Table>
      </Card>
      <Modal
        title={form === undefined ? Locale.UI.Create : Locale.UI.Edit}
        visible={visibleForm}
        onOk={() => { formApi?.submitForm() }}
        onCancel={() => { setVisibleForm(false) }}
        centered
        width={500}
        height={500}
        bodyStyle={{ overflow: 'auto' }}
      >
        <Form
          labelPosition="left"
          labelAlign="left"
          labelWidth={150}
          style={{ paddingRight: '20px' }}
          onSubmit={(values) => {
            if (form === undefined) {
              backendSaveApi(values)
                .then(() => {
                  list();
                  Toast.success(Locale.Cluster.Create);
                  setVisibleForm(false);
                }).catch(() => { Toast.error(Locale.Cluster.ErrorCreate) });
            } else {
              backendUpdateApi(values)
                .then(() => {
                  list();
                  Toast.success(Locale.Cluster.Update);
                  setVisibleForm(false);
                }).catch(() => { Toast.error(Locale.Cluster.ErrorUpdate) });
            }
          }}
          getFormApi={setFormApi}
        >
          <Form.Input
            field="name"
            label="Name"
            trigger='blur'
            rules={[
              { required: true, message: 'required error' },
              { type: 'string', message: 'type error' },
            ]}
            disabled={form !== undefined}
            initValue={form?.name}
          />
          <Form.Input
            field="routingGroup"
            label="RoutingGroup"
            trigger='blur'
            rules={[
              { required: true, message: 'required error' },
              { type: 'string', message: 'type error' },
            ]}
            initValue={form?.routingGroup}
          />
          <Form.Input
            field="proxyTo"
            label="ProxyTo"
            trigger='blur'
            rules={[
              { required: true, message: 'required error' },
              { type: 'string', message: 'type error' },
            ]}
            initValue={form?.proxyTo}
          />
          <Form.Input
            field="externalUrl"
            label="ExternalUrl"
            trigger='blur'
            rules={[
              { required: true, message: 'required error' },
              { type: 'string', message: 'type error' },
            ]}
            initValue={form?.externalUrl}
          />
          <Form.TagInput
            field="tags"
            label="Tags"
            initValue={form?.tags}
            separator={[',']}
            placeholder="Type a tag and press Enter"
          />
          <Form.Switch label="Active" field='active' initValue={form?.active || false} />
        </Form>
      </Modal>
      <Modal
        title={Locale.Cluster.DeleteTitle}
        visible={visibleDelete}
        onOk={remove}
        onCancel={() => { setVisibleDelete(false) }}
        okText={Locale.UI.Delete}
        cancelText={Locale.UI.Cancel}
        okButtonProps={{ type: 'danger', theme: 'solid', loading: deleting, disabled: deleting }}
        cancelButtonProps={{ disabled: deleting }}
        maskClosable={!deleting}
        closable={!deleting}
        closeOnEsc={!deleting}
        centered
        width={460}
      >
        <Text>{Locale.Cluster.DeleteConfirm(deleteTarget?.name ?? '')}</Text>
        <div style={{ marginTop: '8px' }}>
          <Text type="danger">{Locale.UI.DeleteContent}</Text>
        </div>
      </Modal>
    </>
  );
}

const SwitchRender = (props: {
  text: boolean;
  record: BackendData;
  list: () => void;
}) => {
  const access = useAccessStore();
  const [loading, setLoading] = useState(false);

  const handleSwitchChange = (v: boolean) => {
    setLoading(true);
    props.record.active = v;
    backendUpdateApi(props.record)
      .then(() => {
        setLoading(false);
        props.list();
      }).catch(() => { });
  };

  return (
    <Switch
      loading={loading}
      onChange={handleSwitchChange}
      checked={props.text}
      disabled={!access.hasRole(Role.ADMIN)}
      aria-label="active switch"
    />
  );
}
